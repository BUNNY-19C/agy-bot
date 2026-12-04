/**
 * Agy Bot Sidecar HTTP & SSE Server.
 * Pure Node ESM (>=22.13 for node:sqlite), zero external dependencies.
 */

const [nodeMaj, nodeMin] = process.versions.node.split('.').map(Number);
if (nodeMaj < 22 || (nodeMaj === 22 && nodeMin < 13)) {
  console.error(
    `[agy-bot] Node.js >= 22.13.0 is required (for built-in node:sqlite). Current version: v${process.versions.node}`
  );
  process.exit(1);
}

import http from 'node:http';
import { isIP } from 'node:net';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { fileURLToPath, pathToFileURL } from 'node:url';

import { createDatabase, normalizeEngineKind, resolveDataDir } from './server/db.mjs';
import { writeBotPromptFile } from './server/prompts.mjs';
import {
  isAcpAvailable,
  resolveAcpBinary,
  closeAcpClient,
  normalizeAcpProxyConfig,
  redactAcpProxy,
  resolveEffectiveAcpProxy,
  setAcpModelsListener,
  setAcpProxyConfigGetter,
  validateProxyUrl,
} from './server/engine-acp.mjs';
import {
  LOCAL_LLM_PRESETS,
  resolveLocalConfig,
  normalizeLocalBaseUrl,
  listLocalModels,
  isLocalWebSearchAvailable,
} from './server/engine-local.mjs';
import { createSseHub } from './server/sse-hub.mjs';
import { createOrchestrator, nowHHMM } from './server/orchestrator.mjs';
import {
  createNotifier, patchNotificationSettings, resolveNotificationSettings, serializeNotificationSettings,
} from './server/notifier.mjs';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const WEB_DIR = path.join(__dirname, 'web');
const ASSETS_DIR = path.resolve(__dirname, '..', '..', 'assets');

const MAX_BODY_BYTES = 2 * 1024 * 1024;
const AUTH_FAILURE_LIMIT = 10;
const AUTH_FAILURE_WINDOW_MS = 5 * 60_000;
const AUTH_FAILURE_MAX_CLIENTS = 10_000;
const AUTH_FAILURE_SWEEP_MS = 60_000;
const FALLBACK_ACP_MODELS = [
  { modelId: 'gemini-4-neon-high', name: 'Gemini 4 Neon (High)' },
  { modelId: 'gemini-4-hydrogen-high', name: 'Gemini 4 Hydrogen (High)' },
  { modelId: 'claude-opus-5-5-high', name: 'Claude Opus 5.5 (High)' },
  { modelId: 'claude-sonnet-5-5-high', name: 'Claude Sonnet 5.5 (High)' },
  { modelId: 'pro', name: 'Pro (Auto)' },
  { modelId: 'flash', name: 'Flash (Auto)' },
  { modelId: 'gemini-4-hydrogen-low', name: 'Gemini 4 Hydrogen (Low)' },
];
const LOOPBACK_HOST_RE = /^(127\.0\.0\.1|localhost|\[::1\])(:\d+)?$/i;
const TAILSCALE_HOST_RE = /^[a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*\.ts\.net(:\d+)?$/i;

function isLoopbackRemoteAddress(remoteAddress) {
  const addr = String(remoteAddress || '').trim();
  return addr === '127.0.0.1' || addr === '::1' || addr === '::ffff:127.0.0.1';
}

function parseAllowedHosts(raw) {
  return String(raw || '')
    .split(',')
    .map((item) => item.trim().toLowerCase())
    .filter(Boolean);
}

function matchesAllowedHostEntry(hostHeader, entry) {
  const lowerHost = hostHeader.toLowerCase();
  const hostnameOnly = lowerHost.startsWith('[')
    ? lowerHost.replace(/\]:\d+$/, ']')
    : lowerHost.replace(/:\d+$/, '');
  if (entry.startsWith('*.')) {
    const suffix = entry.slice(1);
    return hostnameOnly.endsWith(suffix) && hostnameOnly.length > suffix.length;
  }
  return lowerHost === entry || hostnameOnly === entry;
}

function isAllowedHost(hostHeader, remoteAddress, allowedHosts) {
  const cleanHost = String(hostHeader || '').trim();
  if (!cleanHost) return false;
  if (LOOPBACK_HOST_RE.test(cleanHost)) return true;
  if (!isLoopbackRemoteAddress(remoteAddress)) return false;
  if (TAILSCALE_HOST_RE.test(cleanHost)) return true;
  return Array.isArray(allowedHosts) && allowedHosts.some((entry) => matchesAllowedHostEntry(cleanHost, entry));
}

function isAllowedOrigin(originHeader, hostHeader) {
  const rawOrigin = String(originHeader || '').trim();
  if (!rawOrigin) return true;
  if (rawOrigin === 'null') return false;
  try {
    const originHost = new URL(rawOrigin).host.toLowerCase();
    const cleanHost = String(hostHeader || '').trim().toLowerCase();
    if (!originHost || !cleanHost) return false;
    if (originHost === cleanHost) return true;
    return LOOPBACK_HOST_RE.test(originHost) && LOOPBACK_HOST_RE.test(cleanHost);
  } catch {
    return false;
  }
}

const ALLOWED_IMAGE_MIME = new Map([
  ['.png', 'image/png'],
  ['.jpg', 'image/jpeg'],
  ['.jpeg', 'image/jpeg'],
  ['.webp', 'image/webp'],
  ['.gif', 'image/gif'],
  ['.svg', 'image/svg+xml'],
  ['.avif', 'image/avif'],
]);

const ALLOWED_AVATAR_TYPES = {
  'image/png': {
    ext: 'png',
    mime: 'image/png',
    check: (buf) =>
      buf.length >= 8 && buf[0] === 0x89 && buf[1] === 0x50 && buf[2] === 0x4e && buf[3] === 0x47,
  },
  'image/jpeg': {
    ext: 'jpg',
    mime: 'image/jpeg',
    check: (buf) => buf.length >= 3 && buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff,
  },
  'image/webp': {
    ext: 'webp',
    mime: 'image/webp',
    check: (buf) =>
      buf.length >= 12 &&
      buf.subarray(0, 4).toString('ascii') === 'RIFF' &&
      buf.subarray(8, 12).toString('ascii') === 'WEBP',
  },
  'image/gif': {
    ext: 'gif',
    mime: 'image/gif',
    check: (buf) =>
      buf.length >= 6 &&
      (buf.subarray(0, 6).toString('ascii') === 'GIF87a' ||
        buf.subarray(0, 6).toString('ascii') === 'GIF89a'),
  },
};

const AVATAR_EXT_MIME = new Map([
  ['.png', 'image/png'],
  ['.jpg', 'image/jpeg'],
  ['.webp', 'image/webp'],
  ['.gif', 'image/gif'],
]);

const MAX_UPLOAD_BYTES = 8 * 1024 * 1024;
const PNG_SIGNATURE = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
const MAX_TEXT_INLINE_BYTES = 256 * 1024;
const TEXT_FILE_EXTS = new Set([
  '.txt', '.md', '.json', '.js', '.mjs', '.cjs', '.ts', '.tsx', '.jsx',
  '.py', '.go', '.rs', '.java', '.kt', '.swift', '.c', '.cpp', '.h',
  '.css', '.html', '.xml', '.yaml', '.yml', '.toml', '.sh', '.zsh',
  '.sql', '.csv', '.log', '.ini', '.conf',
]);

function isTextAttachment(buf, ext, mimeType) {
  if (!buf || !buf.length || buf.length > MAX_TEXT_INLINE_BYTES) return false;
  if (buf.includes(0)) return false;
  const cleanMime = String(mimeType || '').toLowerCase().split(';')[0].trim();
  if (
    cleanMime.startsWith('text/') ||
    cleanMime === 'application/json' ||
    cleanMime === 'application/javascript' ||
    cleanMime === 'application/xml'
  ) {
    return true;
  }
  return TEXT_FILE_EXTS.has(String(ext || '').toLowerCase());
}

function uploadTarget(uploadsDir, rawName) {
  const baseName = path.basename(rawName).replace(/[\\/:*?"<>|\x00-\x1f]/g, '_');
  const ext = path.extname(baseName).toLowerCase().replace(/[^a-z0-9.]/g, '').slice(0, 16);
  const stem = (ext ? baseName.slice(0, -ext.length) : baseName)
    .replace(/[^a-zA-Z0-9._\u4e00-\u9fff-]/g, '_').slice(0, 60) || 'file';
  const safeStem = stem.replace(/[^\x20-\x7e]/g, '_').replace(/_+/g, '_').replace(/^_+|_+$/g, '') || 'file';
  const id = `att_${Date.now().toString(36)}_${crypto.randomBytes(3).toString('hex')}`;
  return { id, name: `${stem}${ext}`, ext, path: path.join(uploadsDir, `${id}-${safeStem}${ext}`) };
}

const HEX_COLOR_RE = /^#[0-9a-fA-F]{6}$/;

function isPathWithinRoot(targetPath, rootPath) {
  if (!targetPath || !rootPath) return false;
  const rel = path.relative(rootPath, targetPath);
  return rel === '' || (!rel.startsWith('..') && !path.isAbsolute(rel));
}

async function resolveSafeRoots() {
  const candidates = [os.homedir(), os.tmpdir(), '/tmp'];
  const out = [];
  for (const c of candidates) {
    if (!c) continue;
    try {
      out.push(await fs.realpath(c));
    } catch {
      out.push(path.resolve(c));
    }
  }
  return out;
}

const STATIC_ROUTES = new Map([
  ['/', { file: path.join(WEB_DIR, 'index.html'), type: 'text/html; charset=utf-8' }],
  ['/index.html', { file: path.join(WEB_DIR, 'index.html'), type: 'text/html; charset=utf-8' }],
  ['/manifest.webmanifest', { file: path.join(WEB_DIR, 'manifest.webmanifest'), type: 'application/manifest+json; charset=utf-8' }],
  ['/styles.css', { file: path.join(WEB_DIR, 'styles.css'), type: 'text/css; charset=utf-8' }],
  ['/i18n.js', { file: path.join(WEB_DIR, 'i18n.js'), type: 'application/javascript; charset=utf-8' }],
  ['/app.js', { file: path.join(WEB_DIR, 'app.js'), type: 'application/javascript; charset=utf-8' }],
  ['/logo.svg', { file: path.join(ASSETS_DIR, 'logo.svg'), type: 'image/svg+xml' }],
  ['/favicon.svg', { file: path.join(ASSETS_DIR, 'logo.svg'), type: 'image/svg+xml' }],
  ['/favicon.ico', { file: path.join(ASSETS_DIR, 'logo.svg'), type: 'image/svg+xml' }],
  ['/icon-180.png', { file: path.join(ASSETS_DIR, 'icon-180.png'), type: 'image/png' }],
  ['/icon-192.png', { file: path.join(ASSETS_DIR, 'icon-192.png'), type: 'image/png' }],
  ['/icon-512.png', { file: path.join(ASSETS_DIR, 'icon-512.png'), type: 'image/png' }],
  ['/apple-touch-icon.png', { file: path.join(ASSETS_DIR, 'icon-180.png'), type: 'image/png' }],
]);

const BOT_PALETTES = [
  { color: '#10B981', bg1: '#133A2E', bg2: '#0A211A' },
  { color: '#F472B6', bg1: '#461C36', bg2: '#291020' },
  { color: '#60A5FA', bg1: '#1B365D', bg2: '#0E1E36' },
  { color: '#F59E0B', bg1: '#422C10', bg2: '#271908' },
  { color: '#A78BFA', bg1: '#2E1F4F', bg2: '#1A112C' },
  { color: '#2DD4BF', bg1: '#123A36', bg2: '#09201E' },
];

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.writeHead(statusCode, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'Content-Length': Buffer.byteLength(body),
  });
  res.end(body);
}

function matchesApiToken(candidate, expected) {
  if (!candidate) return false;
  const actual = Buffer.from(candidate);
  return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
}

function readLimit(params, fallback, max) {
  const raw = params.get('limit');
  if (raw === null) return fallback;
  const limit = Number(raw);
  if (!/^\d+$/.test(raw) || !Number.isSafeInteger(limit) || limit < 1) {
    const error = new Error('limit must be a positive integer');
    error.statusCode = 400;
    throw error;
  }
  return Math.min(limit, max);
}

function readJsonBody(req, maxBytes = MAX_BODY_BYTES) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;

    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        const err = new Error('Request payload too large');
        err.statusCode = 413;
        reject(err);
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });

    req.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8').trim();
      if (!raw) {
        resolve({});
        return;
      }
      try {
        resolve(JSON.parse(raw));
      } catch {
        const err = new Error('Invalid JSON payload');
        err.statusCode = 400;
        reject(err);
      }
    });

    req.on('error', (err) => reject(err));
  });
}

function listenOn(server, port, host = '127.0.0.1') {
  return new Promise((resolve, reject) => {
    const onError = (err) => {
      server.off('listening', onListening);
      reject(err);
    };
    const onListening = () => {
      server.off('error', onError);
      const addr = server.address();
      resolve(typeof addr === 'object' && addr ? addr.port : port);
    };
    server.once('error', onError);
    server.once('listening', onListening);
    server.listen(port, host);
  });
}

function closeHttpServer(server) {
  return new Promise((resolve) => {
    if (!server) {
      resolve();
      return;
    }
    try {
      server.close(() => resolve());
      if (typeof server.closeAllConnections === 'function') {
        server.closeAllConnections();
      }
    } catch {
      resolve();
    }
  });
}

function decodeParam(segment) {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

function maskApiKey(key) {
  const clean = String(key || '').trim();
  if (!clean) return '';
  if (clean.length <= 6) return '••••••';
  return `${clean.slice(0, 3)}••••${clean.slice(-2)}`;
}

export async function startServer(opts = {}) {
  const host = opts.host || '127.0.0.1';
  const startedAt = new Date().toISOString();
  const onRestart = typeof opts.onRestart === 'function' ? opts.onRestart : null;
  const allowedHosts = parseAllowedHosts(opts.allowedHosts ?? process.env.AGY_BOT_ALLOWED_HOSTS);
  const apiToken = Buffer.from(String(opts.apiToken ?? process.env.AGY_BOT_API_TOKEN ?? '').trim());
  const authRequired = apiToken.length > 0;
  const disablePublicWebui = process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI === '1';
  const dataDir = opts.dataDir || resolveDataDir();
  const AVATARS_DIR = path.join(dataDir, 'avatars');
  const UPLOADS_DIR = path.join(dataDir, 'uploads');
  const authFailures = new Map();
  let nextAuthFailureSweep = 0;

  function recordAuthFailure(client) {
    const now = Date.now();
    const cutoff = now - AUTH_FAILURE_WINDOW_MS;
    if (now >= nextAuthFailureSweep) {
      for (const [key, failures] of authFailures) {
        if (failures.at(-1) <= cutoff) authFailures.delete(key);
      }
      nextAuthFailureSweep = now + AUTH_FAILURE_SWEEP_MS;
    }

    const failures = authFailures.get(client) ?? [];
    while (failures.length > 0 && failures[0] <= cutoff) failures.shift();
    if (failures.length >= AUTH_FAILURE_LIMIT) {
      return Math.ceil((failures[0] - cutoff) / 1000);
    }

    // Keep existing limits intact when a burst of new addresses fills the map.
    if (!authFailures.has(client) && authFailures.size >= AUTH_FAILURE_MAX_CLIENTS) {
      return Math.ceil((nextAuthFailureSweep - now) / 1000);
    }
    failures.push(now);
    authFailures.set(client, failures);
    return 0;
  }

  async function handleRawUpload(req, res) {
    const rejectLargeUpload = () => {
      res.setHeader('Connection', 'close');
      req.resume();
      sendJson(res, 413, { error: 'Attachment exceeds the 8 MiB limit' });
    };
    if (Number(req.headers['content-length']) > MAX_UPLOAD_BYTES) {
      rejectLargeUpload();
      return;
    }

    const rawName = decodeParam(String(req.headers['x-file-name'] || 'file')).trim();
    const { ext, ...attachment } = uploadTarget(UPLOADS_DIR, rawName);
    const mimeType = String(req.headers['content-type'] || '').trim().toLowerCase();
    const headerMime = mimeType.split(';', 1)[0].trim();
    const extensionMime = ALLOWED_IMAGE_MIME.get(ext);
    const imageMime = headerMime.startsWith('image/') ? headerMime : extensionMime;
    const imageSpec = ALLOWED_AVATAR_TYPES[imageMime];
    const header = Buffer.alloc(4096);
    let size = 0;
    let tooLarge = false;
    let error;
    const tempPath = path.join(UPLOADS_DIR, `.${crypto.randomUUID()}.tmp`);
    await fs.mkdir(UPLOADS_DIR, { recursive: true });
    const file = await fs.open(tempPath, 'wx');
    let renamed = false;
    try {
      try {
        // Keep the socket open long enough to send 413 if a chunk crosses the limit.
        for await (const chunk of req.iterator({ destroyOnReturn: false })) {
          if (size + chunk.length > MAX_UPLOAD_BYTES) {
            tooLarge = true;
            break;
          }
          if (size < header.length) chunk.copy(header, size);
          size += chunk.length;
          await file.writeFile(chunk);
        }
      } finally {
        await file.close();
      }

      const sample = header.subarray(0, Math.min(size, header.length));
      if (!tooLarge) {
        const validImage = imageMime === 'image/png'
          ? sample.subarray(0, PNG_SIGNATURE.length).equals(PNG_SIGNATURE)
          : imageSpec?.check(sample);
        if (!size) error = 'Attachment payload is required';
        else if (imageMime && (!validImage || (extensionMime && extensionMime !== imageMime))) {
          error = 'Invalid or unsupported image attachment';
        } else {
          await fs.rename(tempPath, attachment.path);
          renamed = true;
        }
      }
    } finally {
      if (!renamed) await fs.rm(tempPath, { force: true });
    }

    if (tooLarge) {
      rejectLargeUpload();
      return;
    }
    if (error) {
      sendJson(res, 400, { error });
      return;
    }
    sendJson(res, 201, {
      ok: true,
      attachment: {
        ...attachment,
        mimeType: imageMime || mimeType || 'application/octet-stream',
        size,
        kind: imageMime ? 'image' : 'file',
        isText: !imageMime && size <= MAX_TEXT_INLINE_BYTES &&
          isTextAttachment(header.subarray(0, Math.min(size, header.length)), ext, mimeType),
      },
    });
  }

  async function deleteAvatarFileIfManaged(avatarUrl) {
    const raw = String(avatarUrl || '').trim();
    if (!raw.startsWith('/api/avatars/')) return;
    const filename = raw.slice('/api/avatars/'.length);
    if (!/^[a-zA-Z0-9._-]+$/.test(filename) || filename.includes('..')) return;
    await fs.unlink(path.join(AVATARS_DIR, filename)).catch(() => {});
  }
  const mockEngine =
    opts.mockEngine !== undefined
      ? Boolean(opts.mockEngine)
      : process.env.AGY_BOT_MOCK_ENGINE === '1';

  const envSidecarPort =
    process.env.ANTIGRAVITY_SIDECAR_WEB_PORT !== undefined &&
    process.env.ANTIGRAVITY_SIDECAR_WEB_PORT !== ''
      ? Number(process.env.ANTIGRAVITY_SIDECAR_WEB_PORT)
      : null;

  const envStandalonePort =
    process.env.AGY_BOT_STANDALONE_PORT !== undefined &&
    process.env.AGY_BOT_STANDALONE_PORT !== ''
      ? Number(process.env.AGY_BOT_STANDALONE_PORT)
      : 8790;

  let primaryRequestedPort;
  let secondaryRequestedPort = 0;

  if (opts.port !== undefined) {
    primaryRequestedPort = Number(opts.port);
    if (opts.standalonePort !== undefined) {
      secondaryRequestedPort = Number(opts.standalonePort) || 0;
    }
  } else if (envSidecarPort !== null && !Number.isNaN(envSidecarPort)) {
    primaryRequestedPort = envSidecarPort;
    if (opts.standalonePort !== undefined) {
      secondaryRequestedPort = Number(opts.standalonePort) || 0;
    } else if (!Number.isNaN(envStandalonePort) && envStandalonePort > 0 && envStandalonePort !== primaryRequestedPort) {
      secondaryRequestedPort = envStandalonePort;
    }
  } else {
    primaryRequestedPort = !Number.isNaN(envStandalonePort) && envStandalonePort > 0 ? envStandalonePort : 8790;
    secondaryRequestedPort = 0;
  }

  const db = createDatabase(dataDir);
  db.interruptStaleRuns();
  const savedModels = db.getSetting('acp_models', null);
  let acpModels = Array.isArray(savedModels) && savedModels.length ? savedModels : FALLBACK_ACP_MODELS;
  setAcpModelsListener((models) => {
    if (JSON.stringify(models) === JSON.stringify(acpModels) && acpModels !== FALLBACK_ACP_MODELS) return;
    db.setSetting('acp_models', models);
    acpModels = models;
  });
  const sseHub = createSseHub({
    maxClientsPerPort: opts.maxSseClientsPerPort ?? 2,
    ...opts.sseReplay,
  });
  const recentClientMessages = new Map();
  const CLIENT_MSG_TTL_MS = 60_000;

  function pruneRecentClientMessages(now = Date.now()) {
    for (const [k, entry] of recentClientMessages.entries()) {
      if (now - entry.at > CLIENT_MSG_TTL_MS) {
        recentClientMessages.delete(k);
      }
    }
    while (recentClientMessages.size > 200) {
      const oldestKey = recentClientMessages.keys().next().value;
      if (oldestKey === undefined) break;
      recentClientMessages.delete(oldestKey);
    }
  }

  function getLocalLlmConfig() {
    const stored = db.getSetting('local_llm', null);
    return resolveLocalConfig(stored);
  }

  function getAcpProxyConfig() {
    try {
      return normalizeAcpProxyConfig(db.getSetting('acp_proxy', null));
    } catch {
      return normalizeAcpProxyConfig(null);
    }
  }

  setAcpProxyConfigGetter(() => getAcpProxyConfig());

  async function getPublicProxy() {
    return redactAcpProxy(await resolveEffectiveAcpProxy(getAcpProxyConfig()));
  }

  const getNotificationSettings = () => db.getSetting('notifications', {});
  const notifier = createNotifier({ getSettings: getNotificationSettings });

  function serializeLocalSettings(cfg) {
    const hasApiKey = Boolean(cfg.apiKey);
    return {
      preset: cfg.preset,
      baseUrl: cfg.baseUrl,
      hasApiKey,
      apiKeyMasked: hasApiKey ? maskApiKey(cfg.apiKey) : '',
      presets: Object.values(LOCAL_LLM_PRESETS),
    };
  }

  const orchestrator = createOrchestrator({
    db,
    dataDir,
    sseHub,
    getLocalConfig: getLocalLlmConfig,
    mockEngine,
    permissionTtlMs: opts.permissionTtlMs,
    notifier,
  });

  function resolveCloudEngineKind() {
    return isAcpAvailable() ? 'acp' : 'none';
  }

  function getBootstrapSnapshot() {
    return {
      entities: db.listEntities(),
      activeRuns: orchestrator.getActiveRuns(),
      pendingPermissions: orchestrator.getPendingPermissions(),
      acpAvailable: isAcpAvailable(),
      acpModels,
      latestEventId: sseHub.latestEventId(),
      uiLang: db.getSetting('ui_lang', null),
      uiTheme: db.getSetting('ui_theme', 'dark'),
    };
  }

  let primaryPort = 0;
  let secondaryPort = 0;

  function getStandaloneUrl() {
    if (secondaryPort > 0) {
      return `http://${host}:${secondaryPort}/`;
    }
    if (primaryPort > 0) {
      return `http://${host}:${primaryPort}/`;
    }
    return null;
  }

  async function handleRequest(req, res) {
    const method = (req.method || 'GET').toUpperCase();
    const hostHeader = String(req.headers.host || '').trim();
    const remoteAddress = req.socket.remoteAddress;
    const loopbackHost = LOOPBACK_HOST_RE.test(hostHeader);
    const localRequest = loopbackHost && isLoopbackRemoteAddress(remoteAddress);
    res.setHeader('X-Content-Type-Options', 'nosniff');
    if (!localRequest) res.setHeader('X-Frame-Options', 'DENY');

    const parsedUrl = new URL(req.url || '/', `http://${req.headers.host || '127.0.0.1'}`);
    const pathname = parsedUrl.pathname;

    if (authRequired && pathname.startsWith('/api/')) {
      res.setHeader('Cache-Control', 'no-store');
      res.setHeader('Referrer-Policy', 'no-referrer');
      const bearer = req.headers.authorization?.match(/^Bearer +(.+)$/i)?.[1];
      const queryAuthAllowed = (method === 'GET' || method === 'HEAD') &&
        (pathname === '/api/events' || pathname === '/api/media' || pathname.startsWith('/api/avatars/'));
      if (!matchesApiToken(bearer, apiToken) &&
          !(queryAuthAllowed && matchesApiToken(parsedUrl.searchParams.get('token'), apiToken))) {
        if ((method === 'GET' || method === 'HEAD') && pathname === '/api/health') {
          sendJson(res, 200, { ok: true, authRequired });
          return;
        }
        const connectingIp = req.headers['cf-connecting-ip'];
        const fromAllowedProxy = !loopbackHost && isAllowedHost(hostHeader, remoteAddress, allowedHosts);
        const client = fromAllowedProxy && typeof connectingIp === 'string' && isIP(connectingIp)
          ? connectingIp
          : remoteAddress;
        const retryAfter = recordAuthFailure(client);
        if (retryAfter > 0) {
          res.setHeader('Retry-After', retryAfter);
          sendJson(res, 429, { error: 'Too many authentication failures' });
          return;
        }
        sendJson(res, 401, { error: 'Unauthorized' });
        return;
      }
    }

    if (pathname.startsWith('/api/v2/') ||
        (pathname.startsWith('/api/') && method !== 'GET' && method !== 'HEAD')) {
      if (!isAllowedHost(hostHeader, remoteAddress, allowedHosts)) {
        sendJson(res, 403, { error: 'Forbidden non-loopback Host header' });
        return;
      }
      if (!isAllowedOrigin(req.headers.origin, hostHeader)) {
        sendJson(res, 403, { error: 'Forbidden cross-origin request' });
        return;
      }
    }

    if (method === 'GET' || method === 'HEAD') {
      const staticEntry = STATIC_ROUTES.get(pathname);
      if (staticEntry) {
        if (disablePublicWebui && !localRequest) {
          sendJson(res, 404, { error: 'Not found' });
          return;
        }
        try {
          const buf = await fs.readFile(staticEntry.file);
          res.writeHead(200, {
            'Content-Type': staticEntry.type,
            'Cache-Control': 'no-store',
            'Referrer-Policy': 'no-referrer',
            'Content-Length': buf.length,
          });
          if (method === 'HEAD') {
            res.end();
          } else {
            res.end(buf);
          }
        } catch {
          sendJson(res, 404, { error: 'Static asset not found' });
        }
        return;
      }
    }

    try {
      // GET/HEAD /api/media?path=<absPath>
      if ((method === 'GET' || method === 'HEAD') && pathname === '/api/media') {
        const rawPath = String(parsedUrl.searchParams.get('path') || '').trim();
        if (!rawPath || !path.isAbsolute(rawPath)) {
          sendJson(res, 400, { error: 'Valid absolute path query parameter is required' });
          return;
        }
        const ext = path.extname(rawPath).toLowerCase();
        const mimeType = ALLOWED_IMAGE_MIME.get(ext);
        if (!mimeType) {
          sendJson(res, 403, { error: 'Only allowed image extensions may be served' });
          return;
        }

        let resolvedPath;
        try {
          resolvedPath = await fs.realpath(path.resolve(rawPath));
        } catch {
          sendJson(res, 404, { error: 'Media file not found' });
          return;
        }

        const resolvedExt = path.extname(resolvedPath).toLowerCase();
        const resolvedMime = ALLOWED_IMAGE_MIME.get(resolvedExt);
        const roots = await resolveSafeRoots();
        if (!resolvedMime || !roots.some((root) => isPathWithinRoot(resolvedPath, root))) {
          sendJson(res, 403, { error: 'Access to requested media path is forbidden' });
          return;
        }

        let st;
        try {
          st = await fs.stat(resolvedPath);
        } catch {
          sendJson(res, 404, { error: 'Media file not found' });
          return;
        }
        if (!st.isFile()) {
          sendJson(res, 404, { error: 'Media target is not a regular file' });
          return;
        }

        const buf = method === 'HEAD' ? null : await fs.readFile(resolvedPath);
        res.writeHead(200, {
          'Content-Type': resolvedMime,
          'Cache-Control': 'no-store',
          'Content-Length': buf?.length ?? st.size,
        });
        if (method === 'HEAD') {
          res.end();
        } else {
          res.end(buf);
        }
        return;
      }

      // GET/HEAD /api/avatars/:filename
      const avatarServeMatch = pathname.match(/^\/api\/avatars\/([^/]+)$/);
      if ((method === 'GET' || method === 'HEAD') && avatarServeMatch) {
        const filename = decodeParam(avatarServeMatch[1]);
        if (!filename || !/^[a-zA-Z0-9._-]+$/.test(filename) || filename.includes('..')) {
          sendJson(res, 400, { error: 'Invalid avatar filename' });
          return;
        }
        const ext = path.extname(filename).toLowerCase();
        const mimeType = AVATAR_EXT_MIME.get(ext);
        if (!mimeType) {
          sendJson(res, 403, { error: 'Only allowed avatar extensions may be served' });
          return;
        }
        let avatarsRealRoot;
        let resolvedAvatar;
        try {
          avatarsRealRoot = await fs.realpath(AVATARS_DIR);
          resolvedAvatar = await fs.realpath(path.join(AVATARS_DIR, filename));
        } catch {
          sendJson(res, 404, { error: 'Avatar not found' });
          return;
        }
        if (!isPathWithinRoot(resolvedAvatar, avatarsRealRoot)) {
          sendJson(res, 403, { error: 'Access to requested avatar path is forbidden' });
          return;
        }
        const buf = await fs.readFile(resolvedAvatar);
        res.writeHead(200, {
          'Content-Type': mimeType,
          'Cache-Control': authRequired ? 'no-store' : 'public, max-age=31536000, immutable',
          'Content-Length': buf.length,
        });
        if (method === 'HEAD') {
          res.end();
        } else {
          res.end(buf);
        }
        return;
      }

      // GET /api/health
      if ((method === 'GET' || (authRequired && method === 'HEAD')) && pathname === '/api/health') {
        const cloudEngine = resolveCloudEngineKind();
        const localCfg = getLocalLlmConfig();
        const acpProxy = await getPublicProxy();
        sendJson(res, 200, {
          ok: true,
          authRequired,
          pid: process.pid,
          startedAt,
          cloudEngine,
          acpAvailable: isAcpAvailable(),
          acpBin: resolveAcpBinary() || null,
          acpProxy,
          localWebSearchAvailable: isLocalWebSearchAvailable(),
          localSettings: serializeLocalSettings(localCfg),
          mockEngine,
          port: primaryPort,
          standalonePort: secondaryPort || null,
          standaloneUrl: getStandaloneUrl(),
          sseClients: sseHub.clientCount(),
          uiTheme: db.getSetting('ui_theme', 'dark'),
          activeRunsCount: orchestrator.getActiveRuns().length,
          pendingPermissionsCount: orchestrator.getPendingPermissions().length,
        });
        return;
      }

      // POST /api/system/restart
      if (method === 'POST' && pathname === '/api/system/restart') {
        sendJson(res, 202, {
          ok: true,
          restarting: true,
          pid: process.pid,
          startedAt,
        });
        if (onRestart) {
          setImmediate(() => onRestart());
        } else {
          setTimeout(async () => {
            try {
              await close();
            } finally {
              process.exit(0);
            }
          }, 120);
        }
        return;
      }

      // GET /api/settings/local-llm & PATCH /api/settings/local-llm
      if (pathname === '/api/settings/local-llm') {
        if (method === 'GET') {
          const cfg = getLocalLlmConfig();
          sendJson(res, 200, serializeLocalSettings(cfg));
          return;
        }
        if (method === 'PATCH') {
          const body = await readJsonBody(req);
          const current = getLocalLlmConfig();
          const nextPresetRaw = String(body.preset ?? current.preset).trim().toLowerCase();
          const preset = Object.prototype.hasOwnProperty.call(LOCAL_LLM_PRESETS, nextPresetRaw)
            ? nextPresetRaw
            : 'custom';

          let nextBaseUrl = current.baseUrl;
          if (body.baseUrl !== undefined && String(body.baseUrl).trim()) {
            const candidate = normalizeLocalBaseUrl(body.baseUrl);
            let parsed;
            try {
              parsed = new URL(candidate);
            } catch {
              sendJson(res, 400, { error: 'Invalid baseUrl format' });
              return;
            }
            if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
              sendJson(res, 400, { error: 'baseUrl must use http:// or https://' });
              return;
            }
            nextBaseUrl = candidate;
          } else if (body.preset && LOCAL_LLM_PRESETS[preset] && body.baseUrl === undefined) {
            nextBaseUrl = LOCAL_LLM_PRESETS[preset].defaultUrl;
          }

          let nextApiKey = current.apiKey;
          if (body.clearApiKey === true) {
            nextApiKey = '';
          } else if (typeof body.apiKey === 'string') {
            const trimmed = body.apiKey.trim();
            if (trimmed !== maskApiKey(current.apiKey)) {
              nextApiKey = trimmed;
            }
          }

          db.setSetting('local_llm', {
            preset,
            baseUrl: nextBaseUrl,
            apiKey: nextApiKey,
          });

          const updatedCfg = getLocalLlmConfig();
          const localModels = await listLocalModels({ config: updatedCfg });
          const payload = {
            ...serializeLocalSettings(updatedCfg),
            localLlm: localModels,
          };
          sseHub.broadcast('local_settings_updated', payload);
          sendJson(res, 200, payload);
          return;
        }
      }

      // GET /api/settings/acp-proxy & PATCH /api/settings/acp-proxy
      if (pathname === '/api/settings/acp-proxy') {
        if (method === 'GET') {
          const payload = await getPublicProxy();
          sendJson(res, 200, payload);
          return;
        }

        if (method === 'PATCH') {
          const body = await readJsonBody(req);
          const current = getAcpProxyConfig();
          const modeRaw =
            body.mode !== undefined ? String(body.mode).trim().toLowerCase() : current.mode;
          if (!['auto', 'direct', 'custom'].includes(modeRaw)) {
            sendJson(res, 400, { error: "Proxy mode must be 'auto', 'direct', or 'custom'" });
            return;
          }
          let nextCustomUrl = current.customUrl;
          if (body.customUrl !== undefined || body.url !== undefined) {
            const rawUrl = body.customUrl !== undefined ? body.customUrl : body.url;
            try {
              const validatedUrl = validateProxyUrl(rawUrl, { allowEmpty: modeRaw !== 'custom' });
              const publicUrl = redactAcpProxy(current).customUrl;
              if (validatedUrl !== publicUrl) nextCustomUrl = validatedUrl;
            } catch (err) {
              sendJson(res, 400, { error: err?.message || 'Invalid proxy URL' });
              return;
            }
          } else if (modeRaw === 'custom' && !nextCustomUrl) {
            sendJson(res, 400, { error: 'Proxy URL is required for custom mode' });
            return;
          }

          db.setSetting('acp_proxy', { mode: modeRaw, customUrl: nextCustomUrl });
          await closeAcpClient();
          const payload = await getPublicProxy();
          sseHub.broadcast('acp_proxy_updated', payload);
          sendJson(res, 200, payload);
          return;
        }
      }

      if (pathname === '/api/settings/notifications') {
        if (method === 'GET') {
          sendJson(res, 200, serializeNotificationSettings(resolveNotificationSettings(getNotificationSettings())));
          return;
        }
        if (method === 'PATCH') {
          const body = await readJsonBody(req);
          if (!body || typeof body !== 'object' || Array.isArray(body)) {
            sendJson(res, 400, { error: 'Expected a settings object' });
            return;
          }
          let updates;
          try {
            updates = await patchNotificationSettings(getNotificationSettings(), body);
          } catch (err) {
            sendJson(res, 400, { error: err.message });
            return;
          }
          const updated = { ...getNotificationSettings(), ...updates };
          db.setSetting('notifications', updated);
          sendJson(res, 200, serializeNotificationSettings(resolveNotificationSettings(updated)));
          return;
        }
      }

      // POST /api/settings/lang
      if (method === 'POST' && pathname === '/api/settings/lang') {
        const body = await readJsonBody(req);
        const lang = body.lang === 'zh' ? 'zh' : 'en';
        db.setSetting('ui_lang', lang);
        sendJson(res, 200, { ok: true, lang });
        return;
      }

      // POST /api/settings/theme
      if (method === 'POST' && pathname === '/api/settings/theme') {
        const body = await readJsonBody(req);
        const theme = typeof body?.theme === 'string' ? body.theme.trim().toLowerCase() : '';
        if (theme !== 'dark' && theme !== 'light') {
          sendJson(res, 400, { error: "Theme must be 'dark' or 'light'" });
          return;
        }
        db.setSetting('ui_theme', theme);
        sseHub.broadcast('theme_updated', { theme });
        sendJson(res, 200, { ok: true, theme });
        return;
      }

      // GET /api/local/models (and alias /api/omlx/models)
      if (method === 'GET' && (pathname === '/api/local/models' || pathname === '/api/omlx/models')) {
        const localModels = await listLocalModels({ config: getLocalLlmConfig() });
        sendJson(res, 200, localModels);
        return;
      }

      if (method === 'GET' && pathname === '/api/v2/bootstrap') {
        sendJson(res, 200, {
          ...getBootstrapSnapshot(),
          conversations: db.listConversations({ limit: 100 }),
          notifications: serializeNotificationSettings(resolveNotificationSettings(getNotificationSettings())),
        });
        return;
      }

      if (pathname === '/api/v2/conversations' && method === 'GET') {
        const params = parsedUrl.searchParams;
        const conversations = db.listConversations({
          entityId: params.get('entityId'),
          q: params.get('q'),
          limit: readLimit(params, 50, 200),
        });
        sendJson(res, 200, { conversations });
        return;
      }

      if (pathname === '/api/v2/conversations' && method === 'POST') {
        const { entityId, title } = await readJsonBody(req) || {};
        if (typeof entityId !== 'string' || !entityId.trim() ||
            (title !== undefined && typeof title !== 'string')) {
          sendJson(res, 400, { error: 'A valid entityId and optional title are required' });
          return;
        }
        const conversation = db.createConversation({ entityId: entityId.trim(), title });
        if (!conversation) {
          sendJson(res, 404, { error: 'Entity not found' });
          return;
        }
        sseHub.broadcast('conversation_created', { conversation });
        sendJson(res, 201, { conversation });
        return;
      }

      const conversationMatch = pathname.match(/^\/api\/v2\/conversations\/([^/]+)(?:\/(read|clear|reset))?$/);
      if (conversationMatch) {
        const id = decodeParam(conversationMatch[1]);
        const action = conversationMatch[2];
        if (!action && method === 'PATCH') {
          const { title, pinned } = await readJsonBody(req) || {};
          if ((title !== undefined && typeof title !== 'string') ||
              (pinned !== undefined && typeof pinned !== 'boolean')) {
            sendJson(res, 400, { error: 'title must be a string and pinned must be a boolean' });
            return;
          }
          const cleanTitle = title?.trim();
          const conversation = db.updateConversation(id, {
            title: cleanTitle || undefined,
            titleSource: cleanTitle ? 'user' : undefined,
            pinned,
          });
          if (!conversation) {
            sendJson(res, 404, { error: 'Conversation not found' });
            return;
          }
          orchestrator.broadcastConversation(id);
          sendJson(res, 200, { conversation });
          return;
        }
        if (!action && method === 'DELETE') {
          const { replacementConversation } = orchestrator.deleteConversation(id);
          sendJson(res, 200, { ok: true, id, replacementConversation });
          return;
        }
        if (action && method === 'POST') {
          if (action === 'clear') {
            const { entity, ...result } = orchestrator.clearThread(id);
            sendJson(res, 200, { ok: true, conversationId: id, ...result });
            return;
          }
          const conversation = action === 'read'
            ? db.markConversationRead(id)
            : orchestrator.resetConversation(id);
          if (!conversation) {
            sendJson(res, 404, { error: 'Conversation not found' });
            return;
          }
          if (action === 'read') orchestrator.broadcastConversation(id);
          sendJson(res, 200, { ok: true, conversation });
          return;
        }
      }

      const v2MessageMatch = pathname.match(/^\/api\/v2\/conversations\/([^/]+)\/messages$/);
      if (v2MessageMatch && method === 'GET') {
        const id = decodeParam(v2MessageMatch[1]);
        if (!db.getConversation(id)) {
          sendJson(res, 404, { error: 'Conversation not found' });
          return;
        }
        const before = parsedUrl.searchParams.get('before');
        const limit = readLimit(parsedUrl.searchParams, 50, 200);
        sendJson(res, 200, { conversationId: id, ...db.getMessagePage(id, { limit, before }) });
        return;
      }

      // GET /api/bootstrap
      if (method === 'GET' && pathname === '/api/bootstrap') {
        const localCfg = getLocalLlmConfig();
        const [localLlm, acpProxy] = await Promise.all([
          listLocalModels({ config: localCfg }),
          getPublicProxy(),
        ]);
        const snapshot = getBootstrapSnapshot();
        const messagesByThread = Object.fromEntries(snapshot.entities.map(({ id }) => [id, db.getMessages(id)]));
        sendJson(res, 200, {
          ...snapshot,
          messagesByThread,
          cloudEngine: snapshot.acpAvailable ? 'acp' : 'none',
          acpBin: resolveAcpBinary() || null,
          acpProxy,
          localWebSearchAvailable: isLocalWebSearchAvailable(),
          localSettings: serializeLocalSettings(localCfg),
          localLlm,
          omlx: localLlm,
          mockEngine,
          standaloneUrl: getStandaloneUrl(),
        });
        return;
      }

      // GET /api/events (SSE)
      if (method === 'GET' && pathname === '/api/events') {
        const clientId = String(parsedUrl.searchParams.get('clientId') || '').trim().slice(0, 64);
        const isStandaloneSocket =
          (secondaryPort > 0 && req.socket?.localPort === secondaryPort) ||
          (secondaryPort === 0 && envSidecarPort === null);
        const maxClients =
          opts.maxSseClientsPerPort !== undefined
            ? opts.maxSseClientsPerPort
            : isStandaloneSocket
              ? 8
              : 2;
        const lastEventId = req.headers['last-event-id'] ?? parsedUrl.searchParams.get('lastEventId');
        sseHub.addClient(req, res, { clientId, maxClients, lastEventId });
        return;
      }

      // POST /api/groups
      if (method === 'POST' && pathname === '/api/groups') {
        const body = await readJsonBody(req);
        const name = String(body.name || '').trim();
        if (!name) {
          sendJson(res, 400, { error: 'Group name is required' });
          return;
        }
        const members = Array.isArray(body.members) ? body.members : ['chief'];
        const time = nowHHMM();
        const created = db.createGroup({
          id: body.id ? String(body.id).trim() : undefined,
          name,
          subtitle: body.subtitle ? String(body.subtitle).trim() : undefined,
          members,
          lastTime: time,
        });
        sseHub.broadcast('bot_created', { bot: created, entity: created });
        sseHub.broadcast('conversation_created', { conversation: db.getConversation(created.id) });
        sendJson(res, 201, { group: created, entity: created });
        return;
      }

      // POST /api/bots
      if (method === 'POST' && pathname === '/api/bots') {
        const body = await readJsonBody(req);
        if (body.kind === 'group') {
          const name = String(body.name || '').trim();
          if (!name) {
            sendJson(res, 400, { error: 'Group name is required' });
            return;
          }
          const created = db.createGroup({
            id: body.id ? String(body.id).trim() : undefined,
            name,
            subtitle: body.subtitle ? String(body.subtitle).trim() : undefined,
            members: Array.isArray(body.members) ? body.members : ['chief'],
            lastTime: nowHHMM(),
          });
          sseHub.broadcast('bot_created', { bot: created, entity: created });
          sseHub.broadcast('conversation_created', { conversation: db.getConversation(created.id) });
          sendJson(res, 201, { bot: created, entity: created });
          return;
        }

        const name = String(body.name || '').trim();
        if (!name) {
          sendJson(res, 400, { error: 'Bot name is required' });
          return;
        }

        const lang = db.getSetting('ui_lang', 'en') === 'zh' ? 'zh' : 'en';
        const isZh = lang === 'zh';
        const existing = db.listEntities();
        const palette = BOT_PALETTES[existing.length % BOT_PALETTES.length];
        const role = String(body.role || (isZh ? '垂直领域专员' : 'Domain Specialist')).trim();
        const tone = String(
          body.tone || (isZh ? '结论先行，聚焦事实与可执行建议。' : 'Direct, factual, actionable.')
        ).trim();
        const engine = normalizeEngineKind(body.engine || 'acp');
        const model = String(
          body.model || (engine === 'local' ? '' : 'gemini-4-hydrogen-high')
        ).trim();
        const keywords = String(body.keywords || name).trim();
        const sandbox = body.sandbox === undefined ? 1 : body.sandbox ? 1 : 0;
        const id = body.id
          ? String(body.id).trim()
          : `custom_${Date.now().toString(36)}_${crypto.randomBytes(2).toString('hex')}`;
        const time = nowHHMM();

        const previewCopy = isZh ? `你好，我是${name}` : `Hi, I am ${name}`;
        const created = db.createBot({
          id,
          kind: 'bot',
          name,
          short: body.short ? String(body.short).trim() : undefined,
          role,
          subtitle: `${isZh ? '在线' : 'Online'} · ${role}`,
          color: body.color || palette.color,
          bg1: body.bg1 || palette.bg1,
          bg2: body.bg2 || palette.bg2,
          pinned: 0,
          unread: 0,
          lastTime: time,
          lastPreview: previewCopy,
          engine,
          model,
          tone,
          sandbox,
          skills: Array.isArray(body.skills) ? body.skills : [],
          keywords,
          members: [],
          custom: 1,
        });

        await Promise.resolve(writeBotPromptFile(dataDir, created, lang));

        const updatedBoard = db.getEntity('grp_board');
        if (updatedBoard) {
          sseHub.broadcast('entity_updated', { entity: updatedBoard });
        }

        const welcomeText = isZh
          ? `你好，我是新创建的专员「${name}」，职责为：${role}（关键词：${keywords}）。\n\n你可以直接在这里和我对话，也可以由首席统一派单。`
          : `Hi, I am "${name}" (${role}; keywords: ${keywords}).\n\nYou can chat with me 1-on-1 here, or delegate tasks via Chief.`;

        const welcomeMsg = db.addMessage({
          threadId: created.id,
          role: 'bot',
          senderId: created.id,
          type: 'text',
          text: welcomeText,
          time,
          previewOverride: previewCopy,
          incrementUnread: true,
        });

        const freshBot = db.getEntity(created.id) || created;
        sseHub.broadcast('bot_created', { bot: freshBot, entity: freshBot });
        sseHub.broadcast('conversation_created', { conversation: db.getConversation(freshBot.id) });
        sseHub.broadcast('message_added', { threadId: freshBot.id, message: welcomeMsg });

        sendJson(res, 201, { bot: freshBot, entity: freshBot });
        return;
      }

      // POST /api/bots/:id/reset
      const resetMatch = pathname.match(/^\/api\/bots\/([^/]+)\/reset$/);
      if (method === 'POST' && resetMatch) {
        const botId = decodeParam(resetMatch[1]);
        const existing = db.getEntity(botId);
        if (!existing) {
          sendJson(res, 404, { error: 'Bot not found' });
          return;
        }
        orchestrator.resetConversation(botId);
        const updated = db.getEntity(botId);
        sendJson(res, 200, { ok: true, bot: updated, entity: updated });
        return;
      }

      // POST /api/bots/:id/avatar & DELETE /api/bots/:id/avatar
      const avatarMatch = pathname.match(/^\/api\/bots\/([^/]+)\/avatar$/);
      if (avatarMatch) {
        const botId = decodeParam(avatarMatch[1]);
        const existing = db.getEntity(botId);
        if (!existing) {
          sendJson(res, 404, { error: 'Bot not found' });
          return;
        }

        if (method === 'POST') {
          const body = await readJsonBody(req);
          const dataUrl = String(body?.dataUrl || '').trim();
          const m = dataUrl.match(/^data:(image\/(?:png|jpeg|webp|gif));base64,([A-Za-z0-9+/=\s]+)$/);
          if (!m) {
            sendJson(res, 400, { error: 'Invalid avatar image dataUrl (PNG, JPG, WebP, or GIF required)' });
            return;
          }
          const spec = ALLOWED_AVATAR_TYPES[m[1]];
          if (!spec) {
            sendJson(res, 400, { error: 'Unsupported avatar MIME type' });
            return;
          }
          const buf = Buffer.from(m[2].replace(/\s+/g, ''), 'base64');
          if (!buf.length || buf.length > 1024 * 1024) {
            sendJson(res, 400, { error: 'Avatar image must be between 1 byte and 1MB' });
            return;
          }
          if (!spec.check(buf)) {
            sendJson(res, 400, { error: 'Avatar image binary header does not match MIME type' });
            return;
          }

          await fs.mkdir(AVATARS_DIR, { recursive: true });
          const safeId = String(botId).replace(/[^a-zA-Z0-9_-]/g, '_');
          const filename = `${safeId}-${Date.now()}.${spec.ext}`;
          await fs.writeFile(path.join(AVATARS_DIR, filename), buf);
          await deleteAvatarFileIfManaged(existing.avatarUrl);

          const avatarUrl = `/api/avatars/${filename}`;
          const updated = db.updateBot(botId, { avatarUrl }) || db.getEntity(botId);
          sseHub.broadcast('entity_updated', { entity: updated });
          sendJson(res, 200, { ok: true, avatarUrl, bot: updated, entity: updated });
          return;
        }

        if (method === 'DELETE') {
          await deleteAvatarFileIfManaged(existing.avatarUrl);
          const updated = db.updateBot(botId, { avatarUrl: '' }) || db.getEntity(botId);
          sseHub.broadcast('entity_updated', { entity: updated });
          sendJson(res, 200, { ok: true, bot: updated, entity: updated });
          return;
        }
      }

      // PATCH /api/bots/:id & DELETE /api/bots/:id
      const botMatch = pathname.match(/^\/api\/bots\/([^/]+)$/);
      if (botMatch) {
        const botId = decodeParam(botMatch[1]);

        if (method === 'PATCH') {
          const existing = db.getEntity(botId);
          if (!existing) {
            sendJson(res, 404, { error: 'Bot not found' });
            return;
          }
          const body = await readJsonBody(req);
          const patch = {};
          const allowed = [
            'name',
            'role',
            'tone',
            'engine',
            'model',
            'keywords',
            'sandbox',
            'subtitle',
            'skills',
            'pinned',
            'members',
            'color',
            'bg1',
            'bg2',
          ];
          for (const key of allowed) {
            if (body[key] !== undefined) {
              patch[key] = key === 'sandbox' ? (body[key] ? 1 : 0) : body[key];
            }
          }
          for (const colorKey of ['color', 'bg1', 'bg2']) {
            if (patch[colorKey] !== undefined) {
              const cleanHex = String(patch[colorKey] || '').trim();
              if (!HEX_COLOR_RE.test(cleanHex)) {
                sendJson(res, 400, { error: `Invalid hex color for ${colorKey}` });
                return;
              }
              patch[colorKey] = cleanHex;
            }
          }
          if (patch.name !== undefined) {
            const cleanName = String(patch.name).trim();
            if (cleanName) {
              patch.name = cleanName;
              patch.short = cleanName.slice(0, 2);
            } else {
              delete patch.name;
            }
          }
          if (patch.engine !== undefined) {
            patch.engine = normalizeEngineKind(patch.engine);
            if ((existing.kind === 'chief' || botId === 'chief') && patch.engine === 'local') {
              sendJson(res, 400, {
                error: 'Chief Orchestrator requires Official Antigravity ACP (cloud) engine',
              });
              return;
            }
          }
          if (patch.role !== undefined && patch.subtitle === undefined && existing.kind === 'bot') {
            const isZh = db.getSetting('ui_lang', 'en') === 'zh';
            patch.subtitle = `${isZh ? '在线' : 'Online'} · ${String(patch.role).trim()}`;
          }

          const sessionSettingsChanged = (patch.model !== undefined && patch.model !== existing.model) ||
            (patch.engine !== undefined && patch.engine !== existing.engine) ||
            (patch.role !== undefined && patch.role !== existing.role) ||
            (patch.tone !== undefined && patch.tone !== existing.tone) ||
            (patch.sandbox !== undefined && Boolean(patch.sandbox) !== Boolean(existing.sandbox));

          const { updated, sessionReset } = db.transaction(() => {
            db.updateBot(botId, patch);
            const sessionReset = sessionSettingsChanged && orchestrator.invalidateBotSessions(botId);
            return { updated: db.getEntity(botId), sessionReset };
          });
          if (updated && updated.kind !== 'group') {
            const lang = db.getSetting('ui_lang', 'en') === 'zh' ? 'zh' : 'en';
            await Promise.resolve(writeBotPromptFile(dataDir, updated, lang));
          }
          if (patch.name !== undefined || patch.pinned !== undefined) orchestrator.broadcastConversation(botId);
          else sseHub.broadcast('entity_updated', { entity: updated });
          sendJson(res, 200, { bot: updated, entity: updated, sessionReset });
          return;
        }

        if (method === 'DELETE') {
          const existing = db.getEntity(botId);
          if (!existing) {
            sendJson(res, 404, { error: 'Bot not found' });
            return;
          }
          if (existing.kind === 'chief' || existing.id === 'chief') {
            sendJson(res, 400, { error: 'Cannot delete Chief orchestrator' });
            return;
          }

          orchestrator.deleteBot(botId);
          await deleteAvatarFileIfManaged(existing.avatarUrl);

          const updatedBoard = db.getEntity('grp_board');
          if (updatedBoard) {
            sseHub.broadcast('entity_updated', { entity: updatedBoard });
          }

          const safeId = String(botId).replace(/[^a-zA-Z0-9_-]/g, '_');
          const promptPath = path.join(dataDir, 'prompts', `${safeId}.md`);
          await fs.rm(promptPath, { force: true }).catch(() => {});

          sseHub.broadcast('bot_deleted', { id: botId, botId });
          sendJson(res, 200, { ok: true, id: botId });
          return;
        }
      }

      // POST /api/uploads
      if (method === 'POST' && pathname === '/api/uploads/raw') {
        await handleRawUpload(req, res);
        return;
      }

      if (method === 'POST' && pathname === '/api/uploads') {
        const body = await readJsonBody(req, 12 * 1024 * 1024);
        const rawName = String(body?.name || 'file').trim();
        let mimeType = String(body?.mimeType || '').trim().toLowerCase();
        let base64Payload = String(body?.dataBase64 || '').trim();
        if (!base64Payload && body?.dataUrl) {
          const dm = String(body.dataUrl).trim().match(/^data:([^;]+);base64,([A-Za-z0-9+/=\s]+)$/);
          if (dm) {
            mimeType = mimeType || dm[1].toLowerCase();
            base64Payload = dm[2];
          }
        }
        if (!base64Payload) {
          sendJson(res, 400, { error: 'Attachment payload is required' });
          return;
        }
        const cleanBase64 = base64Payload.replace(/\s+/g, '');
        const buf = Buffer.from(cleanBase64, 'base64');
        if (!buf.length || buf.length > MAX_UPLOAD_BYTES) {
          sendJson(res, 400, { error: 'Attachment must be between 1 byte and 8MB' });
          return;
        }

        const { ext, ...attachment } = uploadTarget(UPLOADS_DIR, rawName);
        const avatarImgSpec = ALLOWED_AVATAR_TYPES[mimeType];
        const isImage = Boolean(avatarImgSpec && avatarImgSpec.check(buf));
        const isText = !isImage && isTextAttachment(buf, ext, mimeType);

        await fs.mkdir(UPLOADS_DIR, { recursive: true });
        await fs.writeFile(attachment.path, buf);

        sendJson(res, 201, {
          ok: true,
          attachment: {
            ...attachment,
            mimeType: mimeType || (isImage ? avatarImgSpec.mime : 'application/octet-stream'),
            size: buf.length,
            kind: isImage ? 'image' : 'file',
            isText,
          },
        });
        return;
      }

      // POST /api/threads/chief/ingest
      if (method === 'POST' && pathname === '/api/threads/chief/ingest') {
        const body = await readJsonBody(req);
        if (!body.text || !String(body.text).trim()) {
          sendJson(res, 400, { error: 'Ingest text is required' });
          return;
        }
        const result = orchestrator.ingestToChief({
          fromBotId: body.fromBotId,
          text: body.text,
        });
        sendJson(res, 200, { ok: true, message: result.message, entity: result.entity });
        return;
      }

      // GET /api/threads/:id/messages & POST /api/threads/:id/messages
      const threadMsgMatch = v2MessageMatch || pathname.match(/^\/api\/threads\/([^/]+)\/messages$/);
      if (threadMsgMatch) {
        const threadId = decodeParam(threadMsgMatch[1]);
        if (!v2MessageMatch && !db.getEntity(threadId)) {
          sendJson(res, 404, { error: 'Thread not found' });
          return;
        }

        if (method === 'GET') {
          const before = parsedUrl.searchParams.get('before');
          const limit = readLimit(parsedUrl.searchParams, before ? 50 : 200, 200);
          sendJson(res, 200, db.getMessagePage(threadId, { limit, before }));
          return;
        }

        if (method === 'POST') {
          const body = await readJsonBody(req) || {};
          const clientMsgId = v2MessageMatch
            ? String(body.clientMsgId ?? '')
            : String(body.clientMsgId || '').trim().slice(0, 64);
          if (v2MessageMatch && !clientMsgId.isWellFormed()) {
            sendJson(res, 400, { error: 'Invalid clientMsgId' });
            return;
          }
          const keyParts = [threadId, clientMsgId];
          const dedupKey = clientMsgId
            ? (v2MessageMatch ? keyParts.map(encodeURIComponent) : keyParts).join(':')
            : '';
          if (v2MessageMatch && dedupKey) {
            const cached = db.getClientMessageDedup(dedupKey);
            if (cached) {
              sendJson(res, cached.status, cached.result);
              return;
            }
          }
          const text = String(body.text || '').trim();
          const rawAttachments = Array.isArray(body.attachments) ? body.attachments : [];
          if (!text && rawAttachments.length === 0) {
            sendJson(res, 400, { error: 'Message text or attachment is required' });
            return;
          }
          if (rawAttachments.length > 5) {
            sendJson(res, 400, { error: 'Maximum 5 attachments per message' });
            return;
          }

          const validatedAttachments = [];
          if (rawAttachments.length > 0) {
            let uploadsRealRoot;
            try {
              uploadsRealRoot = await fs.realpath(UPLOADS_DIR);
            } catch {
              sendJson(res, 400, { error: 'Invalid attachment reference' });
              return;
            }
            for (const att of rawAttachments) {
              const rawAttPath = String(att?.path || '').trim();
              if (!rawAttPath || !path.isAbsolute(rawAttPath)) {
                sendJson(res, 400, { error: 'Invalid attachment path' });
                return;
              }
              let resolvedAttPath;
              try {
                resolvedAttPath = await fs.realpath(path.resolve(rawAttPath));
              } catch {
                sendJson(res, 400, { error: 'Attachment file not found' });
                return;
              }
              if (!isPathWithinRoot(resolvedAttPath, uploadsRealRoot)) {
                sendJson(res, 400, { error: 'Attachment path is outside uploads directory' });
                return;
              }
              const st = await fs.stat(resolvedAttPath).catch(() => null);
              if (!st || !st.isFile()) {
                sendJson(res, 400, { error: 'Attachment is not a valid file' });
                return;
              }
              validatedAttachments.push({
                id: String(att?.id || '').slice(0, 64),
                name: String(att?.name || path.basename(resolvedAttPath)).slice(0, 120),
                path: resolvedAttPath,
                mimeType: String(att?.mimeType || 'application/octet-stream').slice(0, 120),
                size: Number(att?.size || st.size || 0),
                kind: att?.kind === 'image' ? 'image' : 'file',
                isText: Boolean(att?.isText),
              });
            }
          }

          if (!v2MessageMatch && dedupKey) {
            pruneRecentClientMessages();
            const cached = recentClientMessages.get(dedupKey);
            if (cached && Date.now() - cached.at <= CLIENT_MSG_TTL_MS) {
              sendJson(res, cached.status, cached.result);
              return;
            }
          }

          const accept = () => {
            const { conversation, entity, ...result } = orchestrator.handleUserMessage(threadId, text, {
              lang: body.lang,
              attachments: validatedAttachments,
            });
            if (!result.cleared) return { status: 202, result };
            return {
              status: 200,
              result: v2MessageMatch ? { ...result, conversationId: threadId, conversation } : { ...result, entity },
            };
          };
          const { status, result } = v2MessageMatch && dedupKey ? db.acceptClientMessage(dedupKey, accept) : accept();
          if (!v2MessageMatch && dedupKey) {
            recentClientMessages.set(dedupKey, { status, result, at: Date.now() });
          }
          sendJson(res, status, result);
          return;
        }
      }

      // POST /api/threads/:id/read
      const threadReadMatch = pathname.match(/^\/api\/threads\/([^/]+)\/read$/);
      if (method === 'POST' && threadReadMatch) {
        const threadId = decodeParam(threadReadMatch[1]);
        const existing = db.getEntity(threadId);
        if (!existing) {
          sendJson(res, 404, { error: 'Thread not found' });
          return;
        }
        db.markConversationRead(threadId);
        orchestrator.broadcastConversation(threadId);
        const updated = db.getEntity(threadId);
        sendJson(res, 200, { ok: true, entity: updated });
        return;
      }

      // POST /api/threads/:id/clear
      const threadClearMatch = pathname.match(/^\/api\/threads\/([^/]+)\/clear$/);
      if (method === 'POST' && threadClearMatch) {
        const threadId = decodeParam(threadClearMatch[1]);
        const existing = db.getEntity(threadId);
        if (!existing) {
          sendJson(res, 404, { error: 'Thread not found' });
          return;
        }
        const { conversation, ...result } = orchestrator.clearThread(threadId);
        sendJson(res, 200, { ok: true, ...result });
        return;
      }

      // POST /api/permissions/:id
      const permMatch = pathname.match(/^\/api\/permissions\/([^/]+)$/);
      if (method === 'POST' && permMatch) {
        const permId = decodeParam(permMatch[1]);
        const body = await readJsonBody(req);
        const result = orchestrator.resolvePermission(permId, {
          optionId: body.optionId,
          cancelled: Boolean(body.cancelled),
        });
        if (!result.ok) {
          if (result.reason === 'invalid_option') sendJson(res, 400, { error: 'Invalid permission option' });
          else sendJson(res, 404, { error: 'Permission request not found or already resolved' });
          return;
        }
        sendJson(res, 200, result);
        return;
      }

      if (method === 'GET' && pathname === '/api/runs/recent') {
        const limit = readLimit(parsedUrl.searchParams, 50, 200);
        sendJson(res, 200, { runs: db.getRecentRuns(limit) });
        return;
      }

      // POST /api/runs/:id/cancel
      const cancelMatch = pathname.match(/^\/api\/runs\/([^/]+)\/cancel$/);
      if (method === 'POST' && cancelMatch) {
        const runId = decodeParam(cancelMatch[1]);
        const result = orchestrator.cancelRun(runId);
        sendJson(res, 200, { ok: true, ...result });
        return;
      }

      sendJson(res, 404, { error: 'Not found' });
    } catch (err) {
      const code = err?.statusCode || 500;
      sendJson(res, code, { error: err?.message || 'Internal server error' });
    }
  }

  const server = http.createServer((req, res) => {
    handleRequest(req, res).catch((err) => {
      if (!res.headersSent) {
        sendJson(res, 500, { error: err?.message || 'Unhandled server error' });
      }
    });
  });

  primaryPort = await listenOn(server, primaryRequestedPort, host);

  let secondaryServer = null;
  if (secondaryRequestedPort > 0 && secondaryRequestedPort !== primaryPort) {
    const candidate = http.createServer((req, res) => {
      handleRequest(req, res).catch((err) => {
        if (!res.headersSent) {
          sendJson(res, 500, { error: err?.message || 'Unhandled server error' });
        }
      });
    });

    try {
      secondaryPort = await listenOn(candidate, secondaryRequestedPort, host);
      secondaryServer = candidate;
    } catch (err) {
      if (err && err.code === 'EADDRINUSE') {
        console.warn(
          `[agy-bot] Standalone port ${secondaryRequestedPort} is already in use; continuing on primary port ${primaryPort}.`
        );
      } else {
        console.warn(
          `[agy-bot] Failed to bind standalone port ${secondaryRequestedPort}: ${err?.message || err}`
        );
      }
    }
  }

  let closed = false;
  async function close() {
    if (closed) return;
    closed = true;

    await orchestrator.shutdown();
    setAcpProxyConfigGetter(null);
    setAcpModelsListener(null);

    sseHub.closeAll();
    await Promise.all([closeHttpServer(server), closeHttpServer(secondaryServer)]);
    try {
      db.close();
    } catch {
      // ignore close errors
    }
  }

  return {
    server,
    secondaryServer,
    port: primaryPort,
    standalonePort: secondaryPort || null,
    url: `http://${host}:${primaryPort}/`,
    standaloneUrl: getStandaloneUrl(),
    db,
    sseHub,
    orchestrator,
    dataDir,
    close,
  };
}

const isMainEntry =
  Boolean(process.argv[1]) &&
  import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href;

if (isMainEntry) {
  startServer()
    .then((instance) => {
      console.log(
        `[agy-bot] Listening on ${instance.url}` +
          (instance.secondaryServer ? ` and standalone ${instance.standaloneUrl}` : '') +
          ` (dataDir=${instance.dataDir}, acp=${isAcpAvailable()}, mock=${process.env.AGY_BOT_MOCK_ENGINE === '1'})`
      );

      let shuttingDown = false;
      const shutdown = async (signal) => {
        if (shuttingDown) return;
        shuttingDown = true;
        console.log(`[agy-bot] Received ${signal}, shutting down...`);
        await instance.close();
        process.exit(0);
      };

      process.on('SIGINT', () => shutdown('SIGINT'));
      process.on('SIGTERM', () => shutdown('SIGTERM'));
    })
    .catch((err) => {
      console.error('[agy-bot] Failed to start server:', err);
      process.exit(1);
    });
}
