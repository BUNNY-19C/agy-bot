import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import fs from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { Readable } from 'node:stream';
import test from 'node:test';

import { startServer } from '../main.mjs';

async function startTestServer(t, apiToken, options = {}) {
  const dataDir = await fs.mkdtemp(path.join(os.tmpdir(), 'agy-api-token-'));
  let server;
  t.after(async () => {
    await server?.close();
    await fs.rm(dataDir, { recursive: true, force: true });
  });
  server = await startServer({ port: 0, dataDir, mockEngine: true, apiToken, ...options });
  return (route, options) => new Promise((resolve, reject) => {
    // A real Host header is needed to simulate requests forwarded by a tunnel.
    const request = http.request(new URL(route, server.url), options ?? {}, (response) => {
      const isHead = options?.method === 'HEAD';
      if (isHead) response.resume();
      resolve(new Response(isHead ? null : Readable.toWeb(response), {
        status: response.statusCode,
        headers: response.headers,
      }));
    });
    request.on('error', reject);
    request.end();
  });
}

test('API remains open when no token is configured', async (t) => {
  const previousToken = process.env.AGY_BOT_API_TOKEN;
  delete process.env.AGY_BOT_API_TOKEN;
  t.after(() => {
    if (previousToken !== undefined) process.env.AGY_BOT_API_TOKEN = previousToken;
  });
  const request = await startTestServer(t);
  const bootstrap = await request('/api/bootstrap');
  assert.equal(bootstrap.status, 200);
  assert.ok(Array.isArray((await bootstrap.json()).entities));
  const health = await request('/api/health');
  assert.equal((await health.json()).authRequired, false);
});

test('configured API token protects routes while leaving a public health probe', async (t) => {
  const token = randomUUID();
  const request = await startTestServer(t, `  ${token}  `);
  const health = await request('/api/health');
  assert.equal(health.status, 200);
  assert.deepEqual(await health.json(), { ok: true, authRequired: true });

  for (const options of [{}, { headers: { Authorization: `Bearer ${randomUUID()}` } }]) {
    const response = await request('/api/bootstrap', options);
    assert.equal(response.status, 401);
    assert.deepEqual(await response.json(), { error: 'Unauthorized' });
  }

  const bearer = await request('/api/bootstrap', { headers: { Authorization: `Bearer ${token}` } });
  assert.equal(bearer.status, 200);
  assert.equal(bearer.headers.get('Cache-Control'), 'no-store');
  assert.equal(bearer.headers.get('Referrer-Policy'), 'no-referrer');
  assert.ok(Array.isArray((await bearer.json()).entities));

  for (const route of ['/api/bootstrap', '/api/v2/bootstrap', '/api/settings/notifications']) {
    const query = await request(`${route}?token=${token}`);
    assert.equal(query.status, 401);
  }

  const events = await request(`/api/events?token=${token}`);
  assert.equal(events.status, 200);
  assert.equal(events.headers.get('Cache-Control'), 'no-store');
  assert.equal(events.headers.get('Referrer-Policy'), 'no-referrer');
  await events.body.cancel();

  const media = await request(`/api/media?token=${token}`, { method: 'HEAD' });
  assert.equal(media.status, 400);
  const avatar = await request(`/api/avatars/missing.png?token=${token}`);
  assert.equal(avatar.status, 404);
});

test('API auth failures are throttled per trusted proxy client for five minutes', async (t) => {
  const token = randomUUID();
  const host = 'agy.example.com';
  const request = await startTestServer(t, token, { allowedHosts: host });
  let now = Date.now();
  t.mock.method(Date, 'now', () => now);
  const headers = { Host: host, 'CF-Connecting-IP': '203.0.113.7' };

  for (let attempt = 0; attempt < 10; attempt += 1) {
    assert.equal((await request('/api/bootstrap', { headers })).status, 401);
  }

  const limited = await request('/api/v2/bootstrap', { headers });
  assert.equal(limited.status, 429);
  assert.equal(limited.headers.get('Retry-After'), '300');
  assert.equal(limited.headers.get('Cache-Control'), 'no-store');
  assert.equal(limited.headers.get('X-Content-Type-Options'), 'nosniff');
  assert.equal(limited.headers.get('X-Frame-Options'), 'DENY');

  const otherClient = { ...headers, 'CF-Connecting-IP': '2001:db8::8' };
  assert.equal((await request('/api/bootstrap', { headers: otherClient })).status, 401);
  assert.equal((await request('/api/health', { headers })).status, 200);
  const authorized = { ...headers, Authorization: `Bearer ${token}` };
  assert.equal((await request('/api/v2/bootstrap', { headers: authorized })).status, 200);
  assert.equal((await request('/api/bootstrap', { headers })).status, 429);

  now += 60_000;
  const stillLimited = await request('/api/bootstrap', { headers });
  assert.equal(stillLimited.headers.get('Retry-After'), '240');
  now += 240_000;
  assert.equal((await request('/api/bootstrap', { headers })).status, 401);
});

test('direct loopback requests share a socket IP limit despite different forwarded headers', async (t) => {
  const request = await startTestServer(t, randomUUID());
  for (let attempt = 1; attempt <= 11; attempt += 1) {
    const headers = { 'CF-Connecting-IP': `203.0.113.${attempt}` };
    assert.equal((await request('/api/bootstrap', { headers })).status, attempt <= 10 ? 401 : 429);
  }
});

test('Web UI is enabled by default and public frames are denied', async (t) => {
  const previous = process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI;
  delete process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI;
  t.after(() => {
    if (previous !== undefined) process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI = previous;
  });
  const request = await startTestServer(t, randomUUID());
  const home = await request('/', { headers: { Host: 'agy.example.com' } });
  assert.equal(home.status, 200);
  assert.equal(home.headers.get('X-Frame-Options'), 'DENY');
  assert.equal(home.headers.get('X-Content-Type-Options'), 'nosniff');
});

test('AGY_BOT_DISABLE_PUBLIC_WEBUI=1 hides public UI and preserves local frames and API access', async (t) => {
  const previous = process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI;
  process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI = '1';
  t.after(() => {
    if (previous === undefined) delete process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI;
    else process.env.AGY_BOT_DISABLE_PUBLIC_WEBUI = previous;
  });
  const host = 'agy.example.com';
  const token = randomUUID();
  const request = await startTestServer(t, token, { allowedHosts: host });
  const headers = { Host: host };

  for (const route of ['/', '/index.html', '/app.js', '/manifest.webmanifest']) {
    const response = await request(route, { headers });
    assert.equal(response.status, 404);
    assert.equal(response.headers.get('X-Frame-Options'), 'DENY');
  }
  assert.equal((await request('/', { method: 'HEAD', headers })).status, 404);

  const localHome = await request('/');
  assert.equal(localHome.status, 200);
  assert.equal(localHome.headers.get('X-Frame-Options'), null);
  assert.equal(localHome.headers.get('X-Content-Type-Options'), 'nosniff');
  assert.equal((await request('/api/health', { headers })).status, 200);
  const authorized = { ...headers, Authorization: `Bearer ${token}` };
  assert.equal((await request('/api/v2/bootstrap', { headers: authorized })).status, 200);
});
