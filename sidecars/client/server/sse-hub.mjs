/**
 * Server-Sent Events (SSE) hub for Agy Bot sidecar.
 * Pure Node 25 ESM, zero external dependencies.
 */

const KEEPALIVE_INTERVAL_MS = 10_000;
const DEFAULT_MAX_CLIENTS_PER_PORT = 2;

export function createSseHub({
  keepaliveMs = KEEPALIVE_INTERVAL_MS,
  maxClientsPerPort = DEFAULT_MAX_CLIENTS_PER_PORT,
} = {}) {
  /** @type {Map<import('node:http').ServerResponse, { bucket: string, clientId: string, cleanup: () => void }>} */
  const clients = new Map();

  function isResponseDead(res) {
    return Boolean(res.writableEnded || res.destroyed || res.socket?.destroyed);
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
    for (const [res, entry] of Array.from(clients.entries())) {
      if (isResponseDead(res)) {
        entry.cleanup();
        continue;
      }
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
      'Cache-Control': 'no-cache',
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
      if (socket) {
        socket.off('close', cleanup);
        socket.off('error', cleanup);
      }
    };

    clients.set(res, { bucket, clientId, cleanup });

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
    } catch {
      cleanup();
    }
  }

  function broadcast(event, payload) {
    const serialized = `event: ${event}\ndata: ${JSON.stringify(payload)}\n\n`;
    for (const [res, entry] of Array.from(clients.entries())) {
      if (isResponseDead(res)) {
        entry.cleanup();
        continue;
      }
      try {
        res.write(serialized);
      } catch {
        entry.cleanup();
      }
    }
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
    clientCount,
    closeAll,
  };
}
