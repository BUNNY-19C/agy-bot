/**
 * Official Antigravity Agent Client Protocol (ACP) stdio JSON-RPC 2.0 engine.
 * Pure Node ESM, zero external dependencies.
 */

import { execFile, spawn } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { StringDecoder } from 'node:string_decoder';
import { promisify } from 'node:util';

const execFileAsync = promisify(execFile);

let defaultProxyConfigGetter = null;
let defaultModelsListener = null;

export function setAcpProxyConfigGetter(fn) {
  defaultProxyConfigGetter = typeof fn === 'function' ? fn : null;
}

export function setAcpModelsListener(listener) {
  defaultModelsListener = listener;
}

export function redactAcpProxy(proxy) {
  const safe = { ...proxy };
  for (const key of ['customUrl', 'effectiveUrl', 'detectedUrl']) {
    safe[key] = String(safe[key] || '').replace(/^(\w+:\/\/)[^/?#]*@/, '$1');
  }
  return safe;
}

export function validateProxyUrl(raw, { allowEmpty = false } = {}) {
  const trimmed = String(raw || '').trim();
  if (!trimmed) {
    if (allowEmpty) return '';
    throw new Error('Proxy URL is required');
  }
  const candidate = /^[a-z][a-z0-9+.-]*:\/\//i.test(trimmed) ? trimmed : `http://${trimmed}`;
  let parsed;
  try {
    parsed = new URL(candidate);
  } catch {
    throw new Error('Invalid proxy URL');
  }
  if (!['http:', 'https:', 'socks5:', 'socks5h:'].includes(parsed.protocol)) {
    throw new Error('Proxy URL must use http, https, or socks5 protocol');
  }
  if (!parsed.hostname) {
    throw new Error('Proxy URL must include a hostname');
  }
  return parsed.toString().replace(/\/+$/, '');
}

export function normalizeAcpProxyConfig(raw) {
  const modeRaw = String(raw?.mode || 'auto').trim().toLowerCase();
  const mode = modeRaw === 'direct' || modeRaw === 'custom' ? modeRaw : 'auto';
  let customUrl = '';
  try {
    customUrl = validateProxyUrl(raw?.customUrl || raw?.url || '', { allowEmpty: true });
  } catch {
    customUrl = '';
  }
  return { mode, customUrl };
}

export function parseScutilProxyOutput(text) {
  const map = new Map();
  for (const rawLine of String(text || '').split(/\r?\n/)) {
    const m = rawLine.match(/^\s*([A-Za-z0-9_]+)\s*:\s*(.+?)\s*$/);
    if (m) map.set(m[1], m[2]);
  }
  const pick = (enableKey, hostKey, portKey, scheme) => {
    if (map.get(enableKey) !== '1') return '';
    const host = String(map.get(hostKey) || '').trim();
    const port = String(map.get(portKey) || '').trim();
    if (!host || !port || !/^\d+$/.test(port)) return '';
    const hostPart = host.includes(':') && !host.startsWith('[') ? `[${host}]` : host;
    return `${scheme}://${hostPart}:${port}`;
  };
  return (
    pick('HTTPSEnable', 'HTTPSProxy', 'HTTPSPort', 'http') ||
    pick('HTTPEnable', 'HTTPProxy', 'HTTPPort', 'http') ||
    pick('SOCKSEnable', 'SOCKSProxy', 'SOCKSPort', 'socks5') ||
    ''
  );
}

export async function probeLocalProxyReachable(proxyUrl, timeoutMs = 150) {
  let parsed;
  try {
    parsed = new URL(proxyUrl);
  } catch {
    return false;
  }
  const hostname = parsed.hostname.replace(/^\[|\]$/g, '').toLowerCase();
  const isLoopback = hostname === '127.0.0.1' || hostname === 'localhost' || hostname === '::1';
  if (!isLoopback) return true;
  const port = Number(parsed.port || (parsed.protocol === 'https:' ? 443 : 80));
  if (!Number.isFinite(port) || port <= 0) return false;
  return new Promise((resolve) => {
    let settled = false;
    const socket = net.connect({ host: hostname === '::1' ? '::1' : '127.0.0.1', port });
    const done = (ok) => {
      if (settled) return;
      settled = true;
      socket.destroy();
      resolve(ok);
    };
    socket.setTimeout(timeoutMs);
    socket.once('connect', () => done(true));
    socket.once('timeout', () => done(false));
    socket.once('error', () => done(false));
  });
}

export async function resolveEffectiveAcpProxy(rawConfig, env = process.env, platform = process.platform) {
  const cfg = normalizeAcpProxyConfig(rawConfig);
  if (cfg.mode === 'direct') {
    return { mode: 'direct', customUrl: cfg.customUrl, effectiveUrl: '', source: 'direct', detectedUrl: '', reachable: true };
  }
  if (cfg.mode === 'custom') {
    if (!cfg.customUrl) {
      return { mode: 'custom', customUrl: '', effectiveUrl: '', source: 'none', detectedUrl: '', reachable: false };
    }
    const reachable = await probeLocalProxyReachable(cfg.customUrl, 350);
    return {
      mode: 'custom',
      customUrl: cfg.customUrl,
      effectiveUrl: cfg.customUrl,
      source: 'custom',
      detectedUrl: cfg.customUrl,
      reachable,
    };
  }

  let candidate = '';
  let source = 'none';
  const envProxy =
    env.AGY_BOT_UPSTREAM_PROXY ||
    env.HTTPS_PROXY ||
    env.https_proxy ||
    env.HTTP_PROXY ||
    env.http_proxy ||
    '';
  if (String(envProxy).trim()) {
    try {
      candidate = validateProxyUrl(envProxy, { allowEmpty: true });
      if (candidate) source = 'env';
    } catch {
      candidate = '';
    }
  }

  if (!candidate && platform === 'darwin') {
    try {
      const { stdout } = await execFileAsync('scutil', ['--proxy'], { encoding: 'utf8', timeout: 1500 });
      candidate = parseScutilProxyOutput(stdout);
      if (candidate) source = 'system';
    } catch {
      candidate = '';
    }
  }

  if (!candidate) {
    return { mode: 'auto', customUrl: cfg.customUrl, effectiveUrl: '', source: 'none', detectedUrl: '', reachable: true };
  }

  const reachable = await probeLocalProxyReachable(candidate, 150);
  if (!reachable) {
    return {
      mode: 'auto',
      customUrl: cfg.customUrl,
      effectiveUrl: '',
      source: 'unreachable',
      detectedUrl: candidate,
      reachable: false,
    };
  }

  return {
    mode: 'auto',
    customUrl: cfg.customUrl,
    effectiveUrl: candidate,
    source,
    detectedUrl: candidate,
    reachable: true,
  };
}

export function buildAcpChildEnv(baseEnv = process.env, proxyResolution = null) {
  const out = { ...(baseEnv || {}) };
  for (const key of Object.keys(out)) {
    if (/^AGY_BOT_(API_TOKEN|NTFY_(URL|TOKEN)|BARK_URL|WEBHOOK_(URL|SECRET))$/i.test(key)) delete out[key];
  }
  if (proxyResolution?.mode === 'direct') {
    delete out.HTTP_PROXY;
    delete out.HTTPS_PROXY;
    delete out.ALL_PROXY;
    delete out.http_proxy;
    delete out.https_proxy;
    delete out.all_proxy;
    return out;
  }
  const effectiveUrl = String(proxyResolution?.effectiveUrl || '').trim();
  if (effectiveUrl) {
    out.HTTP_PROXY = effectiveUrl;
    out.HTTPS_PROXY = effectiveUrl;
    out.http_proxy = effectiveUrl;
    out.https_proxy = effectiveUrl;
    const existingNoProxy = String(out.NO_PROXY || out.no_proxy || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    const mergedNoProxy = Array.from(new Set([...existingNoProxy, '127.0.0.1', 'localhost', '::1', '*.local'])).join(',');
    out.NO_PROXY = mergedNoProxy;
    out.no_proxy = mergedNoProxy;
  }
  return out;
}

function isExistingFile(filePath) {
  try {
    return Boolean(filePath && fs.existsSync(filePath) && fs.statSync(filePath).isFile());
  } catch {
    return false;
  }
}

export function resolveAcpBinary(env = process.env, platform = process.platform) {
  const customBin = String(env.AGY_BOT_ACP_BIN || '').trim();
  if (customBin) {
    return customBin;
  }

  const exeNames = platform === 'win32' ? ['agy.exe', 'agy.cmd', 'agy.bat', 'agy'] : ['agy'];
  const pathEnv = String(env.PATH || '');
  for (const dir of pathEnv.split(path.delimiter).filter(Boolean)) {
    for (const exe of exeNames) {
      const candidate = path.join(dir, exe);
      if (isExistingFile(candidate)) {
        return candidate;
      }
    }
  }

  const home = os.homedir();
  const fallbacks =
    platform === 'win32'
      ? [
          path.join(env.LOCALAPPDATA || path.join(home, 'AppData', 'Local'), 'agy', 'bin', 'agy.exe'),
          path.join(env.LOCALAPPDATA || path.join(home, 'AppData', 'Local'), 'Programs', 'Antigravity', 'bin', 'agy.cmd'),
          path.join(env.LOCALAPPDATA || path.join(home, 'AppData', 'Local'), 'Programs', 'Antigravity', 'bin', 'agy.exe'),
          path.join(home, '.local', 'bin', 'agy.exe'),
        ]
      : [
          path.join(home, '.local', 'bin', 'agy'),
          '/opt/homebrew/bin/agy',
          '/usr/local/bin/agy',
        ];

  for (const candidate of fallbacks) {
    if (isExistingFile(candidate)) {
      return candidate;
    }
  }

  return '';
}

function resolveAcpCommand(env = process.env) {
  const file = resolveAcpBinary(env);

  let args = ['acp', '--stdio'];
  const rawArgs = String(env.AGY_BOT_ACP_ARGS || '').trim();
  if (rawArgs) {
    try {
      const parsed = JSON.parse(rawArgs);
      if (Array.isArray(parsed)) {
        args = parsed.map((a) => String(a));
      }
    } catch {
      // ignore invalid override JSON and keep default args
    }
  }
  return { file, args };
}

export function isAcpAvailable() {
  try {
    const { file } = resolveAcpCommand();
    return isExistingFile(file);
  } catch {
    return false;
  }
}

export function mapAcpModelId(model) {
  const raw = String(model || '').trim();
  if (!raw) return 'gemini-4-hydrogen-high';
  const lower = raw.toLowerCase();
  if (lower === 'pro' || lower === 'gemini 4 pro') return 'gemini-4-neon-high';
  if (lower === 'flash' || lower === 'gemini 4 flash') return 'gemini-4-hydrogen-high';
  if (lower === 'flash_lite' || lower === 'flash-lite' || lower === 'gemini 4 flash lite') {
    return 'gemini-4-hydrogen-low';
  }
  return raw;
}

function makeAbortError(message = 'ACP turn cancelled') {
  const err = new Error(message);
  err.name = 'AbortError';
  return err;
}

function makeTimeoutError(timeoutMs, reason = '') {
  const err = new Error(reason || `ACP turn timed out after ${timeoutMs}ms`);
  err.name = 'TimeoutError';
  return err;
}

function buildRecoverySystemPrompt(systemPrompt, history) {
  const parts = [];
  if (systemPrompt) {
    parts.push(String(systemPrompt).trim());
  }
  if (Array.isArray(history) && history.length > 0) {
    const lines = [];
    const recent = history.filter(
      (item) =>
        item &&
        item.type !== 'routing_trace' &&
        !item.meta?.error &&
        String(item.content ?? item.text ?? '').trim()
    );
    for (const item of recent.slice(-8)) {
      const speaker = item.role === 'user' ? 'User' : 'Assistant';
      const content = String(item.content ?? item.text ?? '')
        .trim()
        .replace(/\s+/g, ' ')
        .slice(0, 300);
      if (content) {
        lines.push(`- ${speaker}: ${content}`);
      }
    }
    if (lines.length > 0) {
      parts.push(`[Conversation History Summary]\n${lines.join('\n')}`);
    }
  }
  return parts.filter(Boolean).join('\n\n');
}

function formatAcpToolSummary(tc) {
  const name = String(tc?.name || tc?.title || 'tool').trim();
  const args = tc?.args && typeof tc.args === 'object' ? tc.args : {};

  if (name === 'read_file' || name === 'edit_file' || name === 'write_file') {
    const filePath = String(args.Path || args.path || args.file || '').trim();
    if (filePath) return `${name} ${path.basename(filePath)}`;
    return name;
  }
  if (name === 'run_command') {
    const label = String(args.toolSummary || args.CommandLine || args.command || '').trim();
    if (label) return `run_command ${label.slice(0, 60)}`;
    return name;
  }
  if (name === 'search_web' || name === 'web_search') {
    const query = String(args.query || args.q || '').trim();
    if (query) return `${name} ${query.slice(0, 60)}`;
    return name;
  }
  if (tc?.title && tc.title !== name) {
    return `${name} ${String(tc.title).slice(0, 60)}`.trim();
  }
  return name;
}

function normalizeUsage(rawUsage, fallbackUsed = 0) {
  if (!rawUsage || typeof rawUsage !== 'object') {
    if (fallbackUsed > 0) {
      return { inputTokens: fallbackUsed, outputTokens: 0, cacheReadTokens: 0 };
    }
    return null;
  }
  return {
    inputTokens: Number(rawUsage.inputTokens ?? rawUsage.input_tokens ?? fallbackUsed ?? 0),
    outputTokens: Number(rawUsage.outputTokens ?? rawUsage.output_tokens ?? 0),
    cacheReadTokens: Number(
      rawUsage.cachedReadTokens ?? rawUsage.cacheReadTokens ?? rawUsage.cache_read_tokens ?? 0
    ),
    thoughtTokens: Number(rawUsage.thoughtTokens ?? rawUsage.thought_tokens ?? 0),
    totalTokens: Number(rawUsage.totalTokens ?? rawUsage.total_tokens ?? 0),
  };
}

const TERMINAL_TOOL_STATUSES = new Set(['completed', 'failed', 'cancelled', 'canceled', 'rejected']);

async function terminateChild(proc) {
  if (!proc || proc.exitCode !== null || proc.signalCode !== null || !proc.pid) return;
  async function killAndWait(signal, timeoutMs) {
    return new Promise((resolve) => {
      const done = (exited) => {
        clearTimeout(timer);
        proc.off('exit', onExit);
        resolve(exited);
      };
      const onExit = () => done(true);
      const timer = setTimeout(() => done(false), timeoutMs);
      proc.once('exit', onExit);
      try {
        proc.kill(signal);
      } catch {
        // The process may already be exiting.
      }
    });
  }
  if (!(await killAndWait('SIGTERM', 500))) {
    await killAndWait('SIGKILL', 1000);
  }
}

export function createAcpClient(clientOpts = {}) {
  let child = null;
  let initPromise = null;
  let initializing = false;
  let closePromise = null;
  let seq = 0;
  let cachedModels = [];
  let cachedTier = null;

  const pendingRpcs = new Map();
  const loadedSessions = new Set();
  const sessionModels = new Map();
  const sessionModes = new Map();
  const sessionQueues = new Map();
  const sessionListeners = new Map();
  const sessionStates = new Map();

  async function drainSessionIfCancelling(sessionId) {
    const state = sessionId ? sessionStates.get(sessionId) : null;
    if (state?.drainPromise) {
      await state.drainPromise;
    }
  }

  function getBinaryConfig() {
    const resolved = resolveAcpCommand();
    return {
      file: clientOpts.bin || resolved.file,
      args: Array.isArray(clientOpts.args) ? clientOpts.args : resolved.args,
      env: clientOpts.env || process.env,
    };
  }

  function rejectAllPending(err) {
    for (const [id, entry] of pendingRpcs.entries()) {
      clearTimeout(entry.timer);
      entry.reject(err);
      pendingRpcs.delete(id);
    }
  }

  function resetProcessState(err) {
    child = null;
    if (!initializing) initPromise = null;
    for (const listener of sessionListeners.values()) listener.onClose();
    sessionListeners.clear();
    loadedSessions.clear();
    sessionModels.clear();
    sessionModes.clear();
    sessionStates.clear();
    rejectAllPending(err || new Error('ACP server process closed'));
  }

  function writeJsonRpc(payload) {
    if (!child || !child.stdin || child.stdin.destroyed) {
      throw new Error('ACP process stdin is unavailable');
    }
    child.stdin.write(`${JSON.stringify(payload)}\n`);
  }

  function sendNotification(method, params) {
    try {
      if (child && child.stdin && !child.stdin.destroyed) {
        writeJsonRpc({ jsonrpc: '2.0', method, params });
      }
    } catch {
      // best-effort notification
    }
  }

  function sendRequest(method, params, timeoutMs = 60000) {
    const id = ++seq;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        pendingRpcs.delete(id);
        reject(new Error(`ACP RPC timeout (${method}) after ${timeoutMs}ms`));
      }, timeoutMs);
      timer.unref?.();

      pendingRpcs.set(id, { resolve, reject, timer, method });
      try {
        writeJsonRpc({ jsonrpc: '2.0', id, method, params });
      } catch (err) {
        clearTimeout(timer);
        pendingRpcs.delete(id);
        reject(err);
      }
    });
  }

  function handleIncomingLine(proc, line) {
    if (!line) return;
    let msg;
    try {
      msg = JSON.parse(line);
    } catch {
      return;
    }

    // Response to one of our outgoing requests
    if (msg.id !== undefined && (msg.result !== undefined || msg.error !== undefined)) {
      const entry = pendingRpcs.get(msg.id);
      if (!entry) return;
      pendingRpcs.delete(msg.id);
      clearTimeout(entry.timer);
      if (msg.error) {
        const err = new Error(msg.error.message || `ACP error ${msg.error.code || ''}`.trim());
        err.code = msg.error.code;
        err.data = msg.error.data;
        entry.reject(err);
      } else {
        entry.resolve(msg.result);
      }
      return;
    }

    // Server -> Client RPC Request (e.g. session/request_permission)
    if (msg.id !== undefined && msg.method) {
      if (msg.method === 'session/request_permission') {
        const sessionId = msg.params?.sessionId;
        const listener = sessionId ? sessionListeners.get(sessionId) : null;
        const reply = (decision) => {
          if (child !== proc) return;
          const selected = decision?.optionId && !decision.cancelled &&
            sessionListeners.get(sessionId) === listener && listener.canSelect() &&
            Array.isArray(msg.params?.options) &&
            msg.params.options.some((option) => option?.optionId === decision.optionId);
          try {
            writeJsonRpc({
              jsonrpc: '2.0',
              id: msg.id,
              result: selected
                ? { outcome: { outcome: 'selected', optionId: decision.optionId } }
                : { outcome: { outcome: 'cancelled' } },
            });
          } catch {
            // The process may have closed while the decision was pending.
          }
        };
        if (listener?.onPermission) {
          listener.onPermission(msg.params).then(reply, () => reply());
        } else {
          reply();
        }
        return;
      }

      // Unknown server-to-client request -> reply method not found
      try {
        writeJsonRpc({
          jsonrpc: '2.0',
          id: msg.id,
          error: { code: -32601, message: `Unsupported client method: ${msg.method}` },
        });
      } catch {
        // ignore
      }
      return;
    }

    // Notification (session/update)
    if (msg.method === 'session/update') {
      const sessionId = msg.params?.sessionId;
      const listener = sessionId ? sessionListeners.get(sessionId) : null;
      if (listener && typeof listener.onUpdate === 'function') {
        listener.onUpdate(msg.params?.update);
      }
    }
  }

  async function ensureInitialized() {
    if (closePromise) throw new Error('ACP client closed');
    if (initPromise) return initPromise;

    let proc;
    initializing = true;
    initPromise = (async () => {
      const { file, args, env } = getBinaryConfig();
      if (!isExistingFile(file)) {
        throw new Error('ACP binary (agy) not found in PATH or standard Antigravity install paths');
      }

      let spawnEnv = env;
      if (!clientOpts.env) {
        const proxyGetter =
          typeof clientOpts.getProxyConfig === 'function'
            ? clientOpts.getProxyConfig
            : defaultProxyConfigGetter;
        let rawProxyCfg = null;
        if (proxyGetter) {
          try {
            rawProxyCfg = proxyGetter();
          } catch {
            rawProxyCfg = null;
          }
        }
        const proxyResolution = await resolveEffectiveAcpProxy(rawProxyCfg, env);
        spawnEnv = buildAcpChildEnv(env, proxyResolution);
      }

      if (closePromise) throw new Error('ACP client closed');
      const spawnOpts = {
        stdio: ['pipe', 'pipe', 'pipe'],
        env: spawnEnv,
        ...(process.platform === 'win32' && /\.(cmd|bat)$/i.test(file) ? { shell: true } : {}),
      };
      proc = spawn(file, args, spawnOpts);
      child = proc;

      const stdoutDecoder = new StringDecoder('utf8');
      const stderrDecoder = new StringDecoder('utf8');
      let stdoutBuf = '';
      let stderrTail = '';
      proc.stderr.on('data', (chunk) => {
        stderrTail = (stderrTail + stderrDecoder.write(chunk)).slice(-1500);
      });
      proc.stderr.on('end', () => { stderrTail += stderrDecoder.end(); });
      proc.stdin.on('error', (err) => {
        if (child === proc) rejectAllPending(err);
      });

      const consumeStdout = (text) => {
        if (child !== proc) return;
        stdoutBuf += text;
        let idx;
        while ((idx = stdoutBuf.indexOf('\n')) !== -1) {
          const line = stdoutBuf.slice(0, idx).trim();
          stdoutBuf = stdoutBuf.slice(idx + 1);
          handleIncomingLine(proc, line);
        }
      };
      proc.stdout.on('data', (chunk) => consumeStdout(stdoutDecoder.write(chunk)));
      proc.stdout.on('end', () => consumeStdout(`${stdoutDecoder.end()}\n`));

      proc.on('error', (err) => {
        if (child === proc) {
          resetProcessState(err);
        }
      });

      proc.on('exit', () => {
        if (child === proc) {
          for (const listener of sessionListeners.values()) listener.onClose();
        }
      });

      proc.on('close', (code, sig) => {
        if (child === proc) {
          const reason = stderrTail.trim()
            ? `ACP server exited (${code ?? sig}): ${stderrTail.trim().slice(-240)}`
            : `ACP server exited (${code ?? sig})`;
          resetProcessState(new Error(reason));
        }
      });

      await sendRequest(
        'initialize',
        {
          protocolVersion: 1,
          clientCapabilities: {
            fs: { readTextFile: false, writeTextFile: false },
            terminal: false,
          },
          clientInfo: {
            name: 'agy-bot-acp',
            version: '0.2.2',
          },
        },
        clientOpts.initializeTimeoutMs ?? 20000
      );
      if (child !== proc) throw new Error('ACP server closed during initialization');
      initializing = false;
    })().catch(async (err) => {
      await terminateChild(proc);
      if (proc && child === proc) resetProcessState(err);
      initializing = false;
      initPromise = null;
      throw err;
    });

    return initPromise;
  }

  function cacheSessionMetadata(res) {
    if (Array.isArray(res?.models?.availableModels) && res.models.availableModels.length > 0) {
      cachedModels = res.models.availableModels.map((m) => ({
        modelId: m.modelId,
        name: m.name || m.modelId,
      }));
      clientOpts.onModels?.(cachedModels);
    }
    if (res?._meta?.antigravity?.tier) {
      cachedTier = res._meta.antigravity.tier;
    }
  }

  async function ensureSession({ bot, systemPrompt, history, cwd }) {
    const workdir = cwd || process.cwd();
    const existingId = bot?.agyConversationId ? String(bot.agyConversationId).trim() : '';
    const isPoisoned = Boolean(existingId && sessionStates.get(existingId)?.poisoned);

    if (existingId && !isPoisoned && loadedSessions.has(existingId)) {
      return existingId;
    }

    if (existingId && !isPoisoned) {
      try {
        const resumed = await sendRequest(
          'session/resume',
          { sessionId: existingId, cwd: workdir, mcpServers: [] },
          20000
        );
        loadedSessions.add(existingId);
        cacheSessionMetadata(resumed);
        if (resumed?.models?.currentModelId) {
          sessionModels.set(existingId, resumed.models.currentModelId);
        }
        if (resumed?.modes?.currentModeId) {
          sessionModes.set(existingId, resumed.modes.currentModeId);
        }
        return existingId;
      } catch (err) {
        if (err?.code === -32601 || /not implemented|unsupported/i.test(String(err?.message || ''))) {
          try {
            const loaded = await sendRequest(
              'session/load',
              { sessionId: existingId, cwd: workdir, mcpServers: [] },
              20000
            );
            loadedSessions.add(existingId);
            cacheSessionMetadata(loaded);
            if (loaded?.models?.currentModelId) {
              sessionModels.set(existingId, loaded.models.currentModelId);
            }
            if (loaded?.modes?.currentModeId) {
              sessionModes.set(existingId, loaded.modes.currentModeId);
            }
            return existingId;
          } catch {
            // Fall through to fresh session creation with history recovery
          }
        }
      }
    }

    const recoveryPrompt = existingId
      ? buildRecoverySystemPrompt(systemPrompt, history)
      : String(systemPrompt || '').trim();

    const meta = recoveryPrompt
      ? { antigravity: { systemPrompt: { append: recoveryPrompt } } }
      : undefined;

    const created = await sendRequest(
      'session/new',
      {
        cwd: workdir,
        mcpServers: [],
        ...(meta ? { _meta: meta } : {}),
      },
      25000
    );

    const sessionId = created?.sessionId;
    if (!sessionId) {
      throw new Error('ACP session/new returned no sessionId');
    }

    loadedSessions.add(sessionId);
    cacheSessionMetadata(created);
    if (created?.models?.currentModelId) {
      sessionModels.set(sessionId, created.models.currentModelId);
    }
    if (created?.modes?.currentModeId) {
      sessionModes.set(sessionId, created.modes.currentModeId);
    }
    return sessionId;
  }

  async function syncModelAndMode(sessionId, bot) {
    const targetModel = mapAcpModelId(bot?.model);
    if (targetModel && sessionModels.get(sessionId) !== targetModel) {
      try {
        await sendRequest('session/set_model', { sessionId, modelId: targetModel }, 10000);
        sessionModels.set(sessionId, targetModel);
      } catch {
        // Non-fatal: keep session's current available model
      }
    }

    // ACP's default mode requests approval. Explicit auto overrides the sandbox flag.
    const strictMode = bot?.mode === 'strict' || (!bot?.mode && bot?.sandbox === true);
    const targetMode = strictMode ? 'default' : 'auto';
    if (sessionModes.get(sessionId) !== targetMode) {
      try {
        await sendRequest('session/set_mode', { sessionId, modeId: targetMode }, 10000);
        sessionModes.set(sessionId, targetMode);
      } catch {
        if (strictMode) throw new Error('ACP could not enable approval mode for this session');
      }
    }
  }

  function enqueueForSession(queueKey, taskFn) {
    const prev = sessionQueues.get(queueKey) || Promise.resolve();
    const next = prev.then(taskFn, taskFn);
    const tail = next.catch(() => {});
    sessionQueues.set(queueKey, tail);
    tail.then(() => {
      if (sessionQueues.get(queueKey) === tail) sessionQueues.delete(queueKey);
    });
    return next;
  }

  async function runTurn({
    bot,
    sessionKey,
    systemPrompt = '',
    history = [],
    userPrompt,
    cwd,
    onProgress,
    onPermissionRequest,
    signal,
    timeoutMs,
    idleTimeoutMs,
    toolIdleTimeoutMs,
    maxTurnMs,
    cancelDrainTimeoutMs,
  }) {
    if (signal?.aborted) {
      throw signal.reason || makeAbortError();
    }

    const effectiveIdleTimeoutMs =
      idleTimeoutMs !== undefined
        ? Math.max(1, Number(idleTimeoutMs) || 300000)
        : timeoutMs !== undefined
          ? Math.max(1, Number(timeoutMs) || 300000)
          : 300000;
    const effectiveMaxTurnMs =
      maxTurnMs !== undefined
        ? Math.max(1, Number(maxTurnMs) || 1800000)
        : Math.max(effectiveIdleTimeoutMs, 1800000);
    const defaultToolIdleMs = Math.min(effectiveMaxTurnMs, Math.max(effectiveIdleTimeoutMs, 900_000));
    const effectiveToolIdleMs = Math.max(1, Number(toolIdleTimeoutMs ?? clientOpts.toolIdleTimeoutMs) || defaultToolIdleMs);
    const rawDrainMs = cancelDrainTimeoutMs ?? clientOpts.cancelDrainTimeoutMs;
    const effectiveCancelDrainMs =
      rawDrainMs !== undefined ? Math.max(1, Number(rawDrainMs) || 10000) : 10000;

    const queueKey = sessionKey ?? (bot?.id || bot?.agyConversationId || 'default');
    return enqueueForSession(queueKey, async () => {
      if (signal?.aborted) {
        throw signal.reason || makeAbortError();
      }

      const preExistingId = bot?.agyConversationId ? String(bot.agyConversationId).trim() : '';
      if (preExistingId) {
        await drainSessionIfCancelling(preExistingId);
        if (signal?.aborted) {
          throw signal.reason || makeAbortError();
        }
      }

      await ensureInitialized();
      const turnProcess = child;
      const sessionId = await ensureSession({ bot, systemPrompt, history, cwd });
      await drainSessionIfCancelling(sessionId);
      if (signal?.aborted) {
        throw signal.reason || makeAbortError();
      }
      await syncModelAndMode(sessionId, bot);
      if (!turnProcess || child !== turnProcess) throw new Error('ACP server closed before the turn');
      if (signal?.aborted) throw signal.reason || makeAbortError();
      sessionStates.set(sessionId, { phase: 'running', drainPromise: null, poisoned: false });

      let partialText = '';
      let thinking = '';
      let usedTokens = 0;
      const toolMap = new Map();
      const toolOrder = [];
      let settled = false;
      let timeoutError = null;
      const permissions = new AbortController();

      const buildProgressPayload = (status) => {
        const toolCalls = toolOrder.map((id) => toolMap.get(id)).filter(Boolean);
        const completedToolCount = toolCalls.filter((t) => t.status === 'completed').length;
        return {
          status,
          toolCalls,
          partialText,
          thinking,
          steps: [],
          completedToolCount,
          model: sessionModels.get(sessionId) || mapAcpModelId(bot?.model),
          usage: usedTokens > 0 ? { inputTokens: usedTokens, outputTokens: 0, cacheReadTokens: 0 } : null,
        };
      };

      onProgress?.(buildProgressPayload('running'));

      let onAbort = null;
      const abortPromise = new Promise((_, reject) => {
        onAbort = () => {
          settled = true;
          permissions.abort();
          sendNotification('session/cancel', { sessionId });
          reject(timeoutError || signal?.reason || makeAbortError());
        };
        if (signal) {
          if (signal.aborted) {
            onAbort();
            return;
          }
          signal.addEventListener('abort', onAbort, { once: true });
        }
      });

      let idleHandle = null;
      let maxTurnHandle = null;
      let activityPhase = 'waiting_model';
      let pendingPermissionCount = 0;

      function updateToolPhase() {
        activityPhase = [...toolMap.values()].some((tool) => !TERMINAL_TOOL_STATUSES.has(tool.status))
          ? 'waiting_tool'
          : 'waiting_model';
      }

      const pauseIdleWatchdog = () => {
        if (idleHandle) {
          clearTimeout(idleHandle);
          idleHandle = null;
        }
      };

      let rejectTimeout = null;
      const timeoutPromise = new Promise((_, reject) => {
        rejectTimeout = reject;
      });

      const triggerTimeout = (err) => {
        if (settled) return;
        settled = true;
        timeoutError = err;
        permissions.abort();
        pauseIdleWatchdog();
        clearTimeout(maxTurnHandle);
        sendNotification('session/cancel', { sessionId });
        rejectTimeout(err);
      };

      const resetIdleWatchdog = () => {
        pauseIdleWatchdog();
        const phase = pendingPermissionCount > 0 ? 'waiting_permission' : activityPhase;
        if (settled || phase === 'waiting_permission') return;
        const idleMs = phase === 'waiting_tool' ? effectiveToolIdleMs : effectiveIdleTimeoutMs;
        idleHandle = setTimeout(() => {
          triggerTimeout(
            makeTimeoutError(
              idleMs,
              `ACP turn stalled after ${idleMs}ms without activity (${phase})`
            )
          );
        }, idleMs);
        idleHandle.unref?.();
      };

      maxTurnHandle = setTimeout(() => {
        triggerTimeout(makeTimeoutError(effectiveMaxTurnMs));
      }, effectiveMaxTurnMs);
      maxTurnHandle.unref?.();

      resetIdleWatchdog();

      const listener = {
        canSelect: () => !settled && !permissions.signal.aborted,
        onClose: () => permissions.abort(),
        onUpdate(update) {
          if (settled || !update || typeof update !== 'object') return;
          const kind = update.sessionUpdate;

          if (kind === 'agent_thought_chunk') {
            const chunkText = String(update.content?.text || '');
            if (chunkText) {
              activityPhase = 'waiting_model';
              thinking += chunkText;
              onProgress?.(buildProgressPayload('thinking'));
            }
          } else if (kind === 'agent_message_chunk') {
            const chunkText = String(update.content?.text || '');
            if (chunkText) {
              activityPhase = 'waiting_model';
              partialText += chunkText;
              onProgress?.(buildProgressPayload('streaming'));
            }
          } else if (kind === 'tool_call' || kind === 'tool_call_update') {
            const tcId = String(update.toolCallId || `tc_${toolOrder.length + 1}`);
            const prev = toolMap.get(tcId) || { id: tcId, name: 'tool', args: {}, status: 'in_progress' };
            const next = {
              ...prev,
              name: update.name || prev.name,
              args: update.args && typeof update.args === 'object' ? update.args : prev.args,
              title: update.title || prev.title,
              status: update.status || prev.status,
            };
            next.summary = formatAcpToolSummary(next);
            if (!toolMap.has(tcId)) {
              toolOrder.push(tcId);
            }
            toolMap.set(tcId, next);
            updateToolPhase();
            onProgress?.(buildProgressPayload('tool_use'));
          } else if (kind === 'usage_update') {
            if (typeof update.used === 'number') {
              usedTokens = update.used;
            }
          }
          if (kind) resetIdleWatchdog();
        },
        async onPermission(params) {
          if (settled || typeof onPermissionRequest !== 'function') return { cancelled: true };
          pendingPermissionCount += 1;
          resetIdleWatchdog();
          try {
            return await onPermissionRequest({
              sessionId,
              toolCall: params?.toolCall || null,
              options: Array.isArray(params?.options) ? params.options : [],
              signal: permissions.signal,
            });
          } finally {
            pendingPermissionCount -= 1;
            resetIdleWatchdog();
          }
        },
      };
      sessionListeners.set(sessionId, listener);

      let promptRpcPromise = null;
      let promptSettled = false;

      try {
        promptRpcPromise = sendRequest(
          'session/prompt',
          {
            sessionId,
            prompt: [{ type: 'text', text: String(userPrompt || '') }],
          },
          effectiveMaxTurnMs + 5000
        );
        promptRpcPromise.then(
          () => {
            promptSettled = true;
          },
          () => {
            promptSettled = true;
          }
        );

        const promptRes = await Promise.race([promptRpcPromise, abortPromise, timeoutPromise]);
        settled = true;
        const toolCalls = toolOrder.map((id) => toolMap.get(id)).filter(Boolean);
        const completedToolCount = toolCalls.filter((t) => t.status === 'completed').length;

        return {
          text: partialText.trim(),
          thinking: thinking.trim(),
          steps: [],
          toolCalls,
          completedToolCount,
          conversationId: sessionId,
          model: sessionModels.get(sessionId) || mapAcpModelId(bot?.model),
          usage: normalizeUsage(promptRes?.usage, usedTokens),
          stopReason: promptRes?.stopReason || 'end_turn',
        };
      } finally {
        settled = true;
        permissions.abort();
        pauseIdleWatchdog();
        clearTimeout(maxTurnHandle);
        if (signal && onAbort) {
          signal.removeEventListener('abort', onAbort);
        }
        if (sessionListeners.get(sessionId) === listener) sessionListeners.delete(sessionId);

        if (child === turnProcess && promptRpcPromise && !promptSettled) {
          const activePrompt = promptRpcPromise;
          const drainPromise = Promise.race([
            activePrompt.then(
              () => ({ drained: true }),
              () => ({ drained: true })
            ),
            new Promise((resolve) => {
              const t = setTimeout(() => resolve({ drained: false }), effectiveCancelDrainMs);
              t.unref?.();
            }),
          ]).then((outcome) => {
            const cur = sessionStates.get(sessionId);
            if (cur && cur.drainPromise === drainPromise) {
              if (outcome.drained) {
                sessionStates.set(sessionId, { phase: 'idle', drainPromise: null, poisoned: false });
              } else {
                loadedSessions.delete(sessionId);
                sessionModels.delete(sessionId);
                sessionModes.delete(sessionId);
                sessionStates.set(sessionId, { phase: 'idle', drainPromise: null, poisoned: true });
              }
            }
          });
          sessionStates.set(sessionId, { phase: 'cancelling', drainPromise, poisoned: false });
        } else if (child === turnProcess && sessionStates.get(sessionId)?.phase === 'running') {
          sessionStates.set(sessionId, { phase: 'idle', drainPromise: null, poisoned: false });
        }
      }
    });
  }

  function close() {
    if (closePromise) return closePromise;
    closePromise = Promise.resolve().then(async () => {
      const proc = child;
      const pendingInitialization = initializing && initPromise;
      resetProcessState(new Error('ACP client closed'));
      if (pendingInitialization) await pendingInitialization.catch(() => {});
      else await terminateChild(proc);
    });
    return closePromise;
  }

  return {
    runTurn,
    close,
    getAvailableModels: () => [...cachedModels],
    getTier: () => cachedTier,
  };
}

let defaultClient = null;

function getDefaultClient() {
  if (!defaultClient) {
    defaultClient = createAcpClient({ onModels: (models) => defaultModelsListener?.(models) });
  }
  return defaultClient;
}

export function getAcpAvailableModels() {
  return defaultClient ? defaultClient.getAvailableModels() : [];
}

export async function runAcpTurn(opts) {
  return getDefaultClient().runTurn(opts);
}

export async function closeAcpClient() {
  if (!defaultClient) return;
  const c = defaultClient;
  defaultClient = null;
  await c.close();
}
