import { lookup } from 'node:dns/promises';
import http from 'node:http';
import https from 'node:https';
import { BlockList, isIP } from 'node:net';

const MASK = '••••••';
const SEND_TIMEOUT_MS = 8_000;
const DEDUP_TTL_MS = 15 * 60_000;
const URL_SETTINGS = {
  ntfyUrl: 'AGY_BOT_NTFY_URL',
  barkUrl: 'AGY_BOT_BARK_URL',
  webhookUrl: 'AGY_BOT_WEBHOOK_URL',
};
const SECRET_SETTINGS = {
  ntfyToken: 'AGY_BOT_NTFY_TOKEN',
  webhookSecret: 'AGY_BOT_WEBHOOK_SECRET',
};
const TITLES = {
  permission_request: 'Tool approval needed',
  run_completed: 'Run completed',
  run_error: 'Run failed',
};

const blockedAddresses = new BlockList();
for (const [address, prefix] of [
  ['0.0.0.0', 8], ['10.0.0.0', 8], ['100.64.0.0', 10], ['127.0.0.0', 8],
  ['169.254.0.0', 16], ['172.16.0.0', 12], ['192.0.0.0', 24], ['192.0.2.0', 24],
  ['192.88.99.0', 24], ['192.168.0.0', 16], ['198.18.0.0', 15], ['198.51.100.0', 24],
  ['203.0.113.0', 24], ['224.0.0.0', 4], ['240.0.0.0', 4],
]) blockedAddresses.addSubnet(address, prefix, 'ipv4');
for (const [address, prefix] of [
  ['2001::', 23], ['2001:db8::', 32], ['2002::', 16], ['3fff::', 20],
]) blockedAddresses.addSubnet(address, prefix, 'ipv6');
const globalIpv6 = new BlockList();
globalIpv6.addSubnet('2000::', 3, 'ipv6');

function isPublicAddress(address) {
  const family = isIP(address);
  if (family === 4) return !blockedAddresses.check(address, 'ipv4');
  return family === 6 && globalIpv6.check(address, 'ipv6') && !blockedAddresses.check(address, 'ipv6');
}

function parseDestination(raw) {
  let url;
  try {
    url = new URL(raw);
  } catch {
    throw new Error('Notification URL is invalid');
  }
  if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password || url.hash) {
    throw new Error('Notification URL must use HTTP or HTTPS without user info or a fragment');
  }
  return url;
}

export async function validateNotificationDestination(raw, { allowLocal = false, lookupHost = lookup } = {}) {
  const url = parseDestination(raw);
  const host = url.hostname.replace(/^\[|\]$/g, '').toLowerCase();
  const bareHost = host.replace(/\.$/, '');
  if (!allowLocal && (bareHost === 'localhost' || bareHost.endsWith('.localhost'))) {
    throw new Error('Notification URL must resolve to a public address');
  }
  const family = isIP(host);
  const addresses = family ? [{ address: host, family }] : await lookupHost(host, { all: true });
  if (!addresses.length || (!allowLocal && addresses.some(({ address }) => !isPublicAddress(address)))) {
    throw new Error('Notification URL must resolve to a public address');
  }
  return { url, addresses };
}

// Node fetch accepts an Undici dispatcher. Connect to a validated address
// while preserving the URL hostname for Host, TLS SNI and certificate checks.
function pinnedDispatcher(url, addresses, body, headers) {
  const transport = url.protocol === 'https:' ? https : http;
  return {
    dispatch(options, handler) {
      const req = transport.request(url, {
        method: options.method,
        headers,
        agent: false,
        lookup(_host, options, callback) {
          if (options.all) callback(null, addresses);
          else callback(null, addresses[0].address, addresses[0].family);
        },
      });
      req.on('error', (error) => handler.onError(error));
      handler.onConnect((error) => req.destroy(error));
      req.on('response', (res) => {
        const rawHeaders = res.rawHeaders.map((header) => Buffer.from(header));
        const resume = () => res.resume();
        if (handler.onHeaders(res.statusCode, rawHeaders, resume, res.statusMessage) === false) res.pause();
        res.on('error', (error) => handler.onError(error));
        res.on('data', (data) => {
          if (handler.onData(data) === false) res.pause();
        });
        res.on('end', () => handler.onComplete([]));
      });
      req.end(body);
      return true;
    },
  };
}

export function resolveNotificationSettings(stored = {}, env = process.env) {
  const settings = {};
  for (const [key, envKey] of Object.entries(URL_SETTINGS)) {
    settings[key] = String(stored?.[key] ?? env[envKey] ?? '').trim();
  }
  for (const [key, envKey] of Object.entries(SECRET_SETTINGS)) {
    settings[key] = String(env[envKey] ?? '').trim();
  }
  const minRunMs = Number(stored?.minRunMs ?? (env.AGY_BOT_NOTIFY_MIN_RUN_MS || 8000));
  settings.minRunMs = Number.isSafeInteger(minRunMs) && minRunMs >= 0 ? minRunMs : 8000;
  return settings;
}

function maskUrl(raw) {
  if (!raw) return '';
  try {
    const url = parseDestination(raw);
    return url.pathname === '/' && !url.search ? url.origin : `${url.origin}/${MASK}`;
  } catch {
    return MASK;
  }
}

export function serializeNotificationSettings(settings) {
  const result = { minRunMs: settings.minRunMs };
  for (const key of Object.keys(URL_SETTINGS)) result[key] = maskUrl(settings[key]);
  for (const key of Object.keys(SECRET_SETTINGS)) result[key] = settings[key] ? MASK : '';
  return result;
}

export async function patchNotificationSettings(stored, patch, env = process.env) {
  const current = serializeNotificationSettings(resolveNotificationSettings(stored, env));
  for (const [key, envKey] of Object.entries(SECRET_SETTINGS)) {
    if (patch[key] !== undefined && patch[key] !== current[key]) {
      throw new Error(`Set ${envKey} in the server environment`);
    }
  }
  const updates = {};
  for (const key of Object.keys(URL_SETTINGS)) {
    if (patch[key] === undefined || patch[key] === current[key]) continue;
    if (typeof patch[key] !== 'string') throw new Error(`${key} must be a URL or an empty string`);
    const url = patch[key].trim();
    if (url) await validateNotificationDestination(url, { allowLocal: env.AGY_BOT_ALLOW_LOCAL_WEBHOOK === '1' });
    updates[key] = url;
  }
  if (patch.minRunMs !== undefined) {
    if (!Number.isSafeInteger(patch.minRunMs) || patch.minRunMs < 0) {
      throw new Error('minRunMs must be a non-negative integer');
    }
    updates.minRunMs = patch.minRunMs;
  }
  return updates;
}

export function formatNotification(event) {
  if (!Object.hasOwn(TITLES, event.type)) return null;
  const name = (value) => String(value ?? '').replace(/[\x00-\x1f\x7f]/g, ' ').slice(0, 80);
  return {
    eventId: event.eventId,
    type: event.type,
    botName: name(event.botName),
    threadName: name(event.threadName),
    status: event.type === 'permission_request' ? 'waiting_permission' : event.type.slice(4),
    title: TITLES[event.type],
  };
}

export function createNotifier({ getSettings, env = process.env, fetchImpl = fetch, lookupHost = lookup }) {
  const seen = new Map();

  async function send(rawUrl, body, headers) {
    const signal = AbortSignal.timeout(SEND_TIMEOUT_MS);
    const { url, addresses } = await validateNotificationDestination(rawUrl, {
      allowLocal: env.AGY_BOT_ALLOW_LOCAL_WEBHOOK === '1', lookupHost,
    });
    signal.throwIfAborted();
    const response = await fetchImpl(url, {
      method: 'POST', body, headers, signal,
      redirect: 'error',
      dispatcher: pinnedDispatcher(url, addresses, body, headers),
    });
    await response.body?.cancel();
    if (!response.ok) throw new Error(`Notification HTTP ${response.status}`);
  }

  async function deliver(event) {
    const payload = formatNotification(event);
    if (!payload?.eventId) return;
    const settings = resolveNotificationSettings(getSettings(), env);
    if (event.type === 'run_completed' && event.durationMs < settings.minRunMs) return;
    if (!settings.ntfyUrl && !settings.barkUrl && !settings.webhookUrl) return;
    const now = Date.now();
    for (const [id, at] of seen) {
      if (now - at < DEDUP_TTL_MS) break;
      seen.delete(id);
    }
    if (seen.has(event.eventId)) return;
    if (seen.size >= 1000) seen.delete(seen.keys().next().value);
    seen.set(event.eventId, now);

    const highPriority = event.type === 'permission_request';
    const message = [...new Set([payload.threadName, payload.botName].filter(Boolean))].join(' / ') || payload.title;
    const jsonHeaders = { 'Content-Type': 'application/json' };
    const sends = [];
    if (settings.ntfyUrl) {
      const headers = {
        'Content-Type': 'text/plain; charset=utf-8',
        'X-Title': payload.title,
        'X-Priority': highPriority ? '5' : '3',
      };
      if (settings.ntfyToken) headers.Authorization = `Bearer ${settings.ntfyToken}`;
      sends.push(send(settings.ntfyUrl, message, headers));
    }
    if (settings.barkUrl) {
      sends.push(send(settings.barkUrl, JSON.stringify({ title: payload.title, body: message,
        level: highPriority ? 'timeSensitive' : 'active' }), jsonHeaders));
    }
    if (settings.webhookUrl) {
      const headers = { ...jsonHeaders };
      if (settings.webhookSecret) headers.Authorization = `Bearer ${settings.webhookSecret}`;
      sends.push(send(settings.webhookUrl, JSON.stringify(payload), headers));
    }
    return Promise.allSettled(sends);
  }

  return {
    notify(event) {
      setImmediate(() => {
        deliver(event).then((results) => {
          if (results?.some(({ status }) => status === 'rejected')) console.warn('[agy-bot] Notification delivery failed');
        }).catch(() => console.warn('[agy-bot] Notification delivery failed'));
      });
    },
    deliver,
  };
}
