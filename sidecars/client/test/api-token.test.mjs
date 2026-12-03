import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';

import { startServer } from '../main.mjs';

async function startTestServer(t, apiToken) {
  const dataDir = await fs.mkdtemp(path.join(os.tmpdir(), 'agy-api-token-'));
  let server;
  t.after(async () => {
    await server?.close();
    await fs.rm(dataDir, { recursive: true, force: true });
  });
  server = await startServer({ port: 0, dataDir, mockEngine: true, apiToken });
  return (route, options) => fetch(new URL(route, server.url), options);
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
