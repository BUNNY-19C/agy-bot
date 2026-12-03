/**
 * Server-Sent Events (SSE) hub for Agy Bot sidecar.
 * Pure Node 25 ESM, zero external dependencies.
 */

import { randomBytes } from 'node:crypto';

const KEEPALIVE_INTERVAL_MS = 10_000;
const DEFAULT_MAX_CLIENTS_PER_PORT = 2;
const MAX_WRITABLE_BYTES = 512 * 1024;

export function createSseHub({
  keepaliveMs = KEEPALIVE_INTERVAL_MS,
  maxClientsPerPort = DEFAULT_MAX_CLIENTS_PER_PORT,
  maxReplayEvents = 400,
  maxReplayBytes = 2 * 1024 * 1024,
  replayTtlMs = 15 * 60_000,
} = {}) {
  /** @type {Map<import('node:http').ServerResponse, { bucket: string, clientId: string, cleanup: () => void }>} */
  const clients = new Map();
  const generationId = randomBytes(6).toString('hex');
  const history = [];
  let seq = 0;
  let replayFloor = 0;
  let historyBytes = 0;

  const latestEventId = () => `${generationId}:${seq}`;

  function pruneHistory(now = Date.now()) {
    while (history.length && (history.length > maxReplayEvents || historyBytes > maxReplayBytes ||
      now - history[0].at >= replayTtlMs)) {
      const evicted = history.shift();
      replayFloor = evicted.seq;
      historyBytes -= evicted.bytes;
    }
  }

  function isResponseDead(res) {
    return Boolean(res.writableEnded || res.destroyed || res.socket?.destroyed);
  }

  function canWrite(res, entry) {
    if (isResponseDead(res)) {
      entry.cleanup();
      return false;
    }
    if (res.writableLength > MAX_WRITABLE_BYTES) {
      entry.cleanup();
      res.destroy();
      return false;
    }
    return true;
  }

  function evictEntry(res, entry, reason = 'max_clients') {
    try {
      if (!isResponseDead(res)) {
        res.write(`event: superseded\ndata: ${JSON.stringify({ reason })}\n\n`);
        res.end();
        const sock = res.socket;
        if (sock && !sock.destroyed && typeof sock.destroy === 'function') {
          const t = setTimeout(() => {
            if (!sock.destroyed) sock.destroy();
          }, 250);
          if (typeof t.unref === 'function') t.unref();
        }
      }
    } catch {
      // ignore write/end failures during eviction
    }
    entry.cleanup();
  }

  function evictByClientId(bucket, clientId) {
    if (!clientId) return false;
    let evicted = false;
    for (const [res, entry] of Array.from(clients.entries())) {
      if (entry.bucket === bucket && entry.clientId === clientId) {
        evictEntry(res, entry, 'replaced');
        evicted = true;
      }
    }
    return evicted;
  }

  function evictOldestInBucket(bucket) {
    for (const [res, entry] of clients.entries()) {
      if (entry.bucket !== bucket) continue;
      evictEntry(res, entry, 'max_clients');
      return true;
    }
    return false;
  }

  function countBucket(bucket) {
    let count = 0;
    for (const entry of clients.values()) {
      if (entry.bucket === bucket) count += 1;
    }
    return count;
  }

  const timer = setInterval(() => {
    pruneHistory();
    for (const [res, entry] of Array.from(clients.entries())) {
      if (!canWrite(res, entry) || entry.replay) continue;
      try {
        res.write('event: ping\ndata: {}\n\n');
      } catch {
        entry.cleanup();
      }
    }
  }, keepaliveMs);

  if (typeof timer.unref === 'function') {
    timer.unref();
  }

  function addClient(req, res, opts = {}) {
    const bucket = String(req.socket?.localPort || 'default');
    const clientId = String(opts?.clientId || '').trim().slice(0, 64);
    const overrideCap =
      Number.isFinite(opts?.maxClients) && opts.maxClients > 0 ? Math.floor(opts.maxClients) : null;
    const defaultCap =
      Number.isFinite(maxClientsPerPort) && maxClientsPerPort > 0 ? Math.floor(maxClientsPerPort) : 0;
    const cap = overrideCap ?? defaultCap;

    if (clientId) {
      evictByClientId(bucket, clientId);
    }

    if (cap > 0) {
      while (countBucket(bucket) >= cap) {
        if (!evictOldestInBucket(bucket)) break;
      }
    }

    res.writeHead(200, {
      'Content-Type': 'text/event-stream',
      'Cache-Control': res.getHeader?.('Cache-Control') || 'no-cache',
      'Connection': 'keep-alive',
      'X-Accel-Buffering': 'no',
    });

    if (typeof res.flushHeaders === 'function') {
      res.flushHeaders();
    }

    const socket = req.socket;
    let cleaned = false;
    const cleanup = () => {
      if (cleaned) return;
      cleaned = true;
      clients.delete(res);
      req.off('close', cleanup);
      req.off('aborted', cleanup);
      res.off('close', cleanup);
      res.off('error', cleanup);
      res.off('drain', drainReplay);
      if (socket) {
        socket.off('close', cleanup);
        socket.off('error', cleanup);
      }
    };

    const entry = { bucket, clientId, cleanup, replay: null, queuedBytes: 0 };
    clients.set(res, entry);

    function drainReplay() {
      if (!entry.replay || !canWrite(res, entry)) return;
      try {
        while (entry.replay.length) {
          const frame = entry.replay.shift();
          if (frame.live) entry.queuedBytes -= frame.bytes;
          if (!res.write(frame.serialized)) {
            res.once('drain', drainReplay);
            return;
          }
        }
        entry.replay = null;
      } catch {
        cleanup();
        res.destroy();
      }
    }

    req.on('close', cleanup);
    req.on('aborted', cleanup);
    res.on('close', cleanup);
    res.on('error', cleanup);
    if (socket) {
      socket.on('close', cleanup);
      socket.on('error', cleanup);
    }

    try {
      res.write('event: ready\ndata: {"ok":true}\n\n');
      if (opts.lastEventId) {
        pruneHistory();
        const cursor = /^([a-f0-9]+):(\d+)$/.exec(opts.lastEventId);
        const cursorSeq = Number(cursor?.[2]);
        let reason;
        if (!cursor || !Number.isSafeInteger(cursorSeq)) reason = 'invalid_cursor';
        else if (cursor[1] !== generationId) reason = 'generation_changed';
        else if (cursorSeq < replayFloor) reason = 'cursor_expired';
        else if (cursorSeq > seq) reason = 'invalid_cursor';
        if (reason) {
          res.write(`event: resync_required\ndata: ${JSON.stringify({ reason })}\n\n`);
        } else {
          entry.replay = history.filter((frame) => frame.seq > cursorSeq);
          drainReplay();
        }
      }
    } catch {
      cleanup();
    }
  }

  function broadcast(event, payload) {
    const eventSeq = event === 'ping' ? null : ++seq;
    const id = eventSeq === null ? null : latestEventId();
    const serialized = `${id ? `id: ${id}\n` : ''}event: ${event}\ndata: ${JSON.stringify(payload)}\n\n`;
    const bytes = Buffer.byteLength(serialized);
    if (id) {
      const at = Date.now();
      pruneHistory(at);
      // Streaming progress is a full snapshot. Keep the newest frame for a
      // consecutive run/phase with the same set of tool statuses.
      const coalesceKey = event === 'run_status' && payload?.active
        ? JSON.stringify([payload.runId, payload.status, payload.toolCalls?.map(({ id, status }) => [id, status])])
        : null;
      if (coalesceKey && history.at(-1)?.coalesceKey === coalesceKey) {
        historyBytes -= history.pop().bytes;
      }
      history.push({ seq: eventSeq, serialized, bytes, at, coalesceKey });
      historyBytes += bytes;
      pruneHistory(at);
    }
    for (const [res, entry] of Array.from(clients.entries())) {
      if (!canWrite(res, entry)) continue;
      if (entry.replay) {
        if (entry.queuedBytes + bytes > MAX_WRITABLE_BYTES) {
          entry.cleanup();
          res.destroy();
        } else {
          entry.replay.push({ serialized, bytes, live: true });
          entry.queuedBytes += bytes;
        }
        continue;
      }
      try {
        res.write(serialized);
      } catch {
        entry.cleanup();
      }
    }
    return id;
  }

  function clientCount() {
    return clients.size;
  }

  function closeAll() {
    clearInterval(timer);
    for (const [res, entry] of Array.from(clients.entries())) {
      try {
        if (!res.writableEnded && !res.destroyed) {
          res.end();
        }
      } catch {
        // ignore close errors during shutdown
      }
      entry.cleanup();
    }
    clients.clear();
  }

  return {
    addClient,
    broadcast,
    latestEventId,
    clientCount,
    closeAll,
  };
}
