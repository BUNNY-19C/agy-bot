import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { EventEmitter, once } from 'node:events';
import fs from 'node:fs/promises';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { startServer } from '../main.mjs';
import { createAcpClient, resolveAcpBinary } from '../server/engine-acp.mjs';
import { runLocalTurn } from '../server/engine-local.mjs';
import { createNotifier, formatNotification, validateNotificationDestination } from '../server/notifier.mjs';
import { createSseHub } from '../server/sse-hub.mjs';

async function tempDir() {
  const dir = await fs.mkdtemp(path.join(os.tmpdir(), 'agy-phase1-'));
  return { dir, remove: () => fs.rm(dir, { recursive: true, force: true }) };
}

async function listen(t, handler) {
  const server = http.createServer(handler);
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  t.after(() => {
    server.closeAllConnections();
    return new Promise((resolve) => server.close(resolve));
  });
  return `http://127.0.0.1:${server.address().port}`;
}

async function sidecar(t, options = {}) {
  const { dir, remove } = await tempDir();
  const servers = [];
  t.after(async () => {
    for (const server of servers) await server.close();
    await remove();
  });
  const start = async () => {
    const server = await startServer({ port: 0, dataDir: dir, mockEngine: true, apiToken: '', ...options });
    servers.push(server);
    return server;
  };
  return { start, server: await start() };
}

async function requestJson(server, route, patch) {
  const res = await fetch(new URL(route, server.url), patch === undefined ? {} : {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(patch),
  });
  return { status: res.status, body: await res.json() };
}

async function openEvents(t, server, { header, query } = {}) {
  const url = new URL('/api/events', server.url);
  if (query) url.searchParams.set('lastEventId', query);
  const res = await fetch(url, {
    headers: header ? { 'Last-Event-ID': header } : {}, signal: AbortSignal.timeout(5000),
  });
  assert.equal(res.status, 200);
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
  let buffer = '';
  const close = () => reader.cancel().catch(() => {});
  t.after(close);
  async function next() {
    while (!buffer.includes('\n\n')) {
      const { done, value } = await reader.read();
      assert.equal(done, false, 'SSE disconnected before next event');
      buffer += value;
    }
    const end = buffer.indexOf('\n\n');
    const frame = buffer.slice(0, end);
    buffer = buffer.slice(end + 2);
    return {
      event: /^event: (.+)$/m.exec(frame)?.[1],
      id: /^id: (.+)$/m.exec(frame)?.[1],
      data: JSON.parse(/^data: (.+)$/m.exec(frame)[1]),
    };
  }
  assert.equal((await next()).event, 'ready');
  return { close, next };
}

test('v2 bootstrap skips probes and message pages are bounded, ordered and stable across inserts', async (t) => {
  let probes = 0;
  const endpoint = await listen(t, (_req, res) => {
    probes += 1;
    res.end(JSON.stringify({ data: [] }));
  });
  const { server } = await sidecar(t);
  server.db.setSetting('local_llm', { preset: 'custom', baseUrl: endpoint });
  server.db.clearThreadMessages('chief');
  for (let i = 0; i < 205; i += 1) {
    server.db.addMessage({ threadId: 'chief', text: `Message ${i}`, role: 'user' });
  }
  const boot = (await requestJson(server, '/api/v2/bootstrap')).body;
  assert.deepEqual(Object.keys(boot).sort(), [
    'acpAvailable', 'acpModels', 'activeRuns', 'conversations', 'entities', 'latestEventId', 'notifications',
    'pendingPermissions', 'uiLang', 'uiTheme',
  ]);
  assert.equal(probes, 0);
  assert.equal(boot.entities[0].id, 'chief');
  assert.ok(boot.acpModels.length > 0);
  assert.match(boot.latestEventId, /^[a-f0-9]+:0$/);

  const route = '/api/threads/chief/messages';
  const legacy = (await requestJson(server, route)).body;
  assert.equal(legacy.threadId, 'chief');
  assert.equal(legacy.messages.length, 200);
  assert.equal(legacy.messages[0].text, 'Message 5');
  const first = (await requestJson(server, `${route}?limit=3`)).body;
  assert.deepEqual(first.messages.map((message) => message.text), ['Message 202', 'Message 203', 'Message 204']);
  assert.equal(first.hasMore, true);
  server.db.addMessage({ threadId: 'chief', text: 'Concurrent insert', role: 'user' });
  const older = (await requestJson(server, `${route}?limit=2&before=${encodeURIComponent(first.nextCursor)}`)).body;
  assert.deepEqual(older.messages.map((message) => message.text), ['Message 200', 'Message 201']);
  const oldest = (await requestJson(server, `${route}?limit=500&before=${encodeURIComponent(older.nextCursor)}`)).body;
  assert.equal(oldest.messages.length, 200);
  assert.equal(oldest.messages[0].text, 'Message 0');
  assert.equal(oldest.hasMore, false);
  assert.equal(oldest.nextCursor, null);
  assert.equal((await requestJson(server, `${route}?limit=NaN`)).status, 400);
  server.db.clearThreadMessages('chief');
  server.db.addMessage({ threadId: 'chief', text: 'After clear', role: 'user' });
  const cleared = (await requestJson(server, `${route}?before=${encodeURIComponent(first.nextCursor)}`)).body;
  assert.deepEqual(cleared.messages, []);

  const full = (await requestJson(server, '/api/bootstrap')).body;
  assert.ok(full.acpModels.length > 0);
  assert.equal(full.messagesByThread.chief[0].text, 'After clear');
});

test('SSE replays from header or query and resyncs on eviction and server restart', async (t) => {
  const { server, start } = await sidecar(t, { sseReplay: { maxReplayEvents: 3 } });
  const initial = (await requestJson(server, '/api/v2/bootstrap')).body.latestEventId;
  const firstId = server.sseHub.broadcast('message_added', { value: 1 });
  const secondId = server.sseHub.broadcast('entity_updated', { value: 2 });
  const thirdId = server.sseHub.broadcast('message_updated', { value: 3 });
  assert.equal(server.sseHub.broadcast('ping', {}), null);
  const byHeader = await openEvents(t, server, { header: firstId, query: initial });
  assert.deepEqual(await byHeader.next(), { event: 'entity_updated', id: secondId, data: { value: 2 } });
  assert.equal((await byHeader.next()).id, thirdId);
  await byHeader.close();

  const byQuery = await openEvents(t, server, { query: secondId });
  assert.equal((await byQuery.next()).id, thirdId);
  await byQuery.close();

  server.sseHub.broadcast('thread_cleared', { value: 4 });
  const stale = await openEvents(t, server, { header: initial });
  assert.deepEqual(await stale.next(), { event: 'resync_required', id: undefined, data: { reason: 'cursor_expired' } });
  await stale.close();

  await server.close();
  const restarted = await start();
  const oldProcess = await openEvents(t, restarted, { header: thirdId });
  assert.equal((await oldProcess.next()).data.reason, 'generation_changed');
  await oldProcess.close();
});

test('SSE coalesces progress, enforces byte and TTL bounds, and evicts slow sockets', (t) => {
  let now = 1000;
  t.mock.method(Date, 'now', () => now);
  const hub = createSseHub({ replayTtlMs: 100, maxReplayBytes: 1000 });
  t.after(() => hub.closeAll());
  function addClient(lastEventId) {
    const req = new EventEmitter();
    const res = new EventEmitter();
    res.frames = [];
    res.writeHead = () => {};
    res.write = (frame) => res.frames.push(frame);
    res.end = () => res.emit('close');
    res.destroy = () => { res.destroyed = true; res.emit('close'); };
    hub.addClient(req, res, { lastEventId, maxClients: 10 });
    return res;
  }

  const start = hub.latestEventId();
  const initial = hub.broadcast('run_status', { runId: 'run1', status: 'running', active: true });
  hub.broadcast('run_status', { runId: 'run1', status: 'streaming', active: true, partialText: 'x'.repeat(700) });
  const latest = hub.broadcast('run_status', { runId: 'run1', status: 'streaming', active: true, partialText: 'x'.repeat(710) });
  const replay = addClient(start);
  assert.equal(replay.frames.length, 3);
  assert.ok(replay.frames[1].includes(initial));
  assert.ok(replay.frames[2].includes(latest));
  replay.writableLength = 512 * 1024 + 1;
  hub.broadcast('message_added', { text: 'y'.repeat(1000) });
  assert.equal(replay.destroyed, true);
  assert.equal(hub.clientCount(), 0);
  assert.match(addClient(start).frames[1], /cursor_expired/);

  const afterLarge = hub.latestEventId();
  hub.broadcast('permission_resolved', { id: 'perm1' });
  now += 100;
  assert.match(addClient(afterLarge).frames[1], /cursor_expired/);
});

test('startup marks stale runs interrupted and uses saved model discovery results', async (t) => {
  const { server, start } = await sidecar(t);
  const models = [{ modelId: 'discovered-model', name: 'Discovered Model' }];
  server.db.setSetting('acp_models', models);
  const run = { threadId: 'chief', threadName: 'Chief', botId: 'chief', botName: 'Chief', startedAt: Date.now() };
  for (const status of ['running', 'waiting_permission', 'completed']) {
    server.db.saveRun({ ...run, runId: status }, status);
  }
  await server.close();
  const restarted = await start();
  const { runs } = (await requestJson(restarted, '/api/runs/recent')).body;
  assert.equal(runs.find((run) => run.runId === 'running').status, 'interrupted');
  assert.equal(runs.find((run) => run.runId === 'waiting_permission').status, 'interrupted');
  assert.equal(runs.find((run) => run.runId === 'completed').status, 'completed');
  assert.deepEqual((await requestJson(restarted, '/api/v2/bootstrap')).body.acpModels, models);
});

test('proxy credentials stay out of health, bootstrap, settings and SSE', async (t) => {
  const { server } = await sidecar(t);
  const sse = await openEvents(t, server);
  const password = randomUUID();
  // Match a previously saved configuration that contains user info.
  const raw = `http://proxy-user:${password}@proxy.example:8080`;
  server.db.setSetting('acp_proxy', { mode: 'custom', customUrl: raw });
  for (const route of ['/api/health', '/api/bootstrap', '/api/settings/acp-proxy']) {
    const { status, body } = await requestJson(server, route);
    assert.equal(status, 200);
    const proxy = body.acpProxy || body;
    for (const key of ['customUrl', 'effectiveUrl', 'detectedUrl']) {
      assert.equal(proxy[key], 'http://proxy.example:8080');
    }
  }
  const response = await requestJson(server, '/api/settings/acp-proxy', { customUrl: 'http://proxy.example:8080' });
  assert.equal(response.status, 200);
  assert.equal(server.db.getSetting('acp_proxy').customUrl, raw);
  const frame = await sse.next();
  assert.equal(frame.event, 'acp_proxy_updated');
  assert.equal(frame.data.effectiveUrl, 'http://proxy.example:8080');
  assert.equal(JSON.stringify(frame).includes(password), false);
  await sse.close();
});

test('notifier formats providers, deduplicates, gates quick completions, and refuses redirects', async (t) => {
  const deliveries = [];
  const endpoint = await listen(t, async (req, res) => {
    req.setEncoding('utf8');
    let body = '';
    for await (const chunk of req) body += chunk;
    deliveries.push({ path: req.url, headers: req.headers, body });
    if (req.url === '/redirect') res.writeHead(307, { Location: '/unexpected' });
    res.end('ok');
  });
  const env = {
    AGY_BOT_ALLOW_LOCAL_WEBHOOK: '1',
    AGY_BOT_NTFY_TOKEN: randomUUID(),
    AGY_BOT_WEBHOOK_SECRET: randomUUID(),
  };
  const host = endpoint.replace('127.0.0.1', 'notifications.invalid');
  let settings = { ntfyUrl: `${host}/ntfy`, barkUrl: `${host}/bark`, webhookUrl: `${host}/webhook` };
  const notifier = createNotifier({
    env, getSettings: () => settings,
    lookupHost: async () => [{ address: '127.0.0.1', family: 4 }],
  });
  const event = {
    eventId: 'e1', type: 'permission_request', botName: '专员', threadName: 'Chief',
    toolCall: { command: 'private argument' }, transcript: 'private conversation',
  };
  assert.deepEqual((await notifier.deliver(event)).map(({ status }) => status), ['fulfilled', 'fulfilled', 'fulfilled']);
  await notifier.deliver(event);
  await notifier.deliver({ ...event, eventId: 'e2', type: 'run_completed', durationMs: 7999 });
  assert.equal(deliveries.length, 3);
  const ntfy = deliveries.find((entry) => entry.path === '/ntfy');
  assert.equal(ntfy.body, 'Chief / 专员');
  assert.equal(ntfy.headers.host, new URL(host).host);
  assert.equal(ntfy.headers['x-priority'], '5');
  assert.equal(ntfy.headers.authorization, `Bearer ${env.AGY_BOT_NTFY_TOKEN}`);
  const bark = deliveries.find((entry) => entry.path === '/bark');
  assert.deepEqual(JSON.parse(bark.body), { title: 'Tool approval needed', body: 'Chief / 专员', level: 'timeSensitive' });
  const webhook = deliveries.find((entry) => entry.path === '/webhook');
  assert.equal(webhook.headers.authorization, `Bearer ${env.AGY_BOT_WEBHOOK_SECRET}`);
  assert.deepEqual(JSON.parse(webhook.body), {
    eventId: 'e1', type: 'permission_request', botName: '专员', threadName: 'Chief',
    status: 'waiting_permission', title: 'Tool approval needed',
  });
  assert.equal(formatNotification({ ...event, type: 'unknown' }), null);

  settings = { webhookUrl: `${endpoint}/webhook`, minRunMs: 0 };
  await notifier.deliver({ ...event, eventId: 'e2', type: 'run_completed', durationMs: 1 });
  assert.equal(JSON.parse(deliveries.at(-1).body).status, 'completed');
  settings = { webhookUrl: `${endpoint}/redirect` };
  const [redirect] = await notifier.deliver({ ...event, eventId: 'e3', type: 'run_error' });
  assert.equal(redirect.status, 'rejected');
  assert.equal(deliveries.at(-1).path, '/redirect');
  assert.equal(deliveries.length, 5);
});

test('notification destinations reject internal addresses, mixed DNS and non-HTTP URLs', async () => {
  for (const url of [
    'file:///tmp/notifications', 'http://localhost./', 'http://127.1/', 'http://10.42.0.2/',
    'http://100.64.0.1/', 'http://169.254.1.2/', 'http://192.0.2.1/', 'http://[::1]/',
    'http://[::ffff:127.0.0.1]/', 'http://[fd00::1]/', 'http://[2001:db8::1]/',
  ]) {
    await assert.rejects(validateNotificationDestination(url), /public address|HTTP or HTTPS/);
  }
  const publicAddress = { address: '8.8.8.8', family: 4 };
  const lookupHost = async () => [publicAddress, { address: '192.168.1.1', family: 4 }];
  await assert.rejects(validateNotificationDestination('https://notification.invalid/', { lookupHost }), /public address/);
  const allowed = await validateNotificationDestination('https://notification.invalid/', { lookupHost: async () => [publicAddress] });
  assert.deepEqual(allowed.addresses, [publicAddress]);
  assert.equal((await validateNotificationDestination('http://127.0.0.1/', { allowLocal: true })).addresses[0].family, 4);
});

test('notification settings persist masked URLs, use environment secrets and validate PATCH', async (t) => {
  const ntfyToken = randomUUID();
  const webhookSecret = randomUUID();
  const savedEnv = { ...process.env };
  process.env.AGY_BOT_NTFY_TOKEN = ntfyToken;
  process.env.AGY_BOT_WEBHOOK_SECRET = webhookSecret;
  delete process.env.AGY_BOT_ALLOW_LOCAL_WEBHOOK;
  t.after(() => {
    for (const key of ['AGY_BOT_NTFY_TOKEN', 'AGY_BOT_WEBHOOK_SECRET', 'AGY_BOT_ALLOW_LOCAL_WEBHOOK']) {
      if (savedEnv[key] === undefined) delete process.env[key];
      else process.env[key] = savedEnv[key];
    }
  });
  const { server } = await sidecar(t);
  const route = '/api/settings/notifications';
  const settings = (await requestJson(server, route)).body;
  assert.equal(settings.ntfyToken, '••••••');
  assert.equal(settings.webhookSecret, '••••••');
  assert.equal((await requestJson(server, route, { webhookUrl: 'http://127.0.0.1:8/hook' })).status, 400);
  assert.equal((await requestJson(server, route, { webhookSecret })).status, 400);
  assert.equal((await requestJson(server, route, { minRunMs: -1 })).status, 400);
  const webhookUrl = 'https://8.8.8.8/notifications';
  const patched = await requestJson(server, route, { webhookUrl, minRunMs: 0, ntfyToken: settings.ntfyToken });
  assert.equal(patched.status, 200);
  assert.equal(patched.body.webhookUrl, 'https://8.8.8.8/••••••');
  assert.equal(patched.body.minRunMs, 0);
  assert.deepEqual(server.db.getSetting('notifications'), { webhookUrl, minRunMs: 0 });
  assert.deepEqual((await requestJson(server, route, patched.body)).body, patched.body);
  assert.deepEqual((await requestJson(server, route)).body, patched.body);
});

const ACP_FIXTURE = String.raw`
import { existsSync, writeFileSync } from 'node:fs';
import { createInterface } from 'node:readline';

const [pidFile, holdFile] = process.argv.slice(2);
let sessionCount = 0;
let prompt;
let mode = 'auto';
const send = (msg) => process.stdout.write(JSON.stringify({ jsonrpc: '2.0', ...msg }) + '\n');
const answer = (id, result = {}) => send({ id, result });
const update = (sessionId, sessionUpdate, fields) => send({
  method: 'session/update', params: { sessionId, update: { sessionUpdate, ...fields } },
});
const splitWrite = (stream, text) => {
  const buf = Buffer.from(text);
  const at = buf.indexOf(Buffer.from('中')) + 1;
  stream.write(buf.subarray(0, at));
  setTimeout(() => stream.write(buf.subarray(at)), 35);
};

createInterface({ input: process.stdin }).on('line', (line) => {
  const msg = JSON.parse(line);
  const sid = msg.params?.sessionId;
  if (msg.method === 'initialize') {
    writeFileSync(pidFile, String(process.pid));
    if (!existsSync(holdFile)) answer(msg.id, { protocolVersion: 1 });
  } else if (msg.method === 'session/new') {
    mode = 'auto';
    answer(msg.id, { sessionId: 's' + ++sessionCount, modes: { currentModeId: mode } });
  } else if (msg.method === 'session/set_mode') {
    mode = msg.params.modeId;
    answer(msg.id);
  } else if (msg.method === 'session/prompt') {
    prompt = msg.id;
    const what = msg.params.prompt[0].text;
    if (what === 'unicode') {
      splitWrite(process.stdout, JSON.stringify({
        jsonrpc: '2.0', method: 'session/update', params: { sessionId: sid, update: {
          sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: '中文 ' + mode },
        } },
      }) + '\n');
      setTimeout(() => answer(msg.id), 80);
    } else if (what === 'stderr') {
      splitWrite(process.stderr, '中文错误\n');
      setTimeout(() => process.exit(23), 100);
    } else if (what === 'permission') {
      send({ method: 'session/request_permission', id: 777,
        params: { sessionId: sid, options: [{ optionId: 'allow_once' }] } });
    } else if (what.startsWith('tool')) {
      update(sid, 'tool_call', { toolCallId: 'a', status: 'in_progress' });
      update(sid, 'tool_call', { toolCallId: 'b', status: 'in_progress' });
      update(sid, 'tool_call_update', { toolCallId: 'a', status: 'completed' });
      if (what === 'tool-terminal') update(sid, 'tool_call_update', { toolCallId: 'b', status: 'failed' });
      if (what === 'tool-thought') update(sid, 'agent_thought_chunk', { content: { text: 'thinking' } });
      if (what === 'tool-text') update(sid, 'agent_message_chunk', { content: { text: 'answering' } });
      if (what === 'tool-completes') {
        setTimeout(() => {
          update(sid, 'tool_call_update', { toolCallId: 'b', status: 'completed' });
          update(sid, 'agent_message_chunk', { content: { text: 'tool finished' } });
          answer(msg.id);
        }, 280);
      }
    }
  } else if (msg.method === 'session/cancel') {
    answer(prompt, { stopReason: 'cancelled' });
  } else if (msg.id === 777 && msg.result?.outcome?.optionId === 'allow_once') {
    answer(prompt);
  } else if (msg.method) {
    answer(msg.id);
  }
});
`;

async function acpFixture(t, options = {}) {
  const { dir, remove } = await tempDir();
  const script = path.join(dir, 'mock-acp.mjs');
  const pidFile = path.join(dir, 'pid');
  const holdFile = path.join(dir, 'hold');
  await fs.writeFile(script, ACP_FIXTURE);
  const client = createAcpClient({ bin: process.execPath, args: [script, pidFile, holdFile], env: process.env, ...options });
  t.after(async () => {
    await client.close();
    await remove();
  });
  return { client, pidFile, holdFile };
}

test('ACP decodes split UTF-8 and maps sandbox to approval mode unless auto is explicit', async (t) => {
  const { client } = await acpFixture(t);
  const sandbox = { id: 'sandboxed', sandbox: true };
  assert.equal((await client.runTurn({ bot: sandbox, userPrompt: 'unicode' })).text, '中文 default');
  assert.equal((await client.runTurn({ bot: { ...sandbox, mode: 'auto' }, userPrompt: 'unicode' })).text, '中文 auto');
  await assert.rejects(client.runTurn({ bot: sandbox, userPrompt: 'stderr' }), /中文错误/);
});

test('ACP watchdog gives tools longer than models and suspends idle timeout during approval', async (t) => {
  const { client } = await acpFixture(t);
  const options = { bot: { id: 'watchdog' }, idleTimeoutMs: 160, toolIdleTimeoutMs: 500, maxTurnMs: 2500 };
  const completed = await client.runTurn({ ...options, userPrompt: 'tool-completes' });
  assert.equal(completed.text, 'tool finished');
  assert.equal(completed.completedToolCount, 2);
  await client.runTurn({
    ...options, userPrompt: 'permission',
    async onPermissionRequest({ options }) {
      await new Promise((resolve) => setTimeout(resolve, 250));
      return { optionId: options[0].optionId };
    },
  });
  for (const prompt of ['model', 'tool-terminal', 'tool-thought', 'tool-text']) {
    await assert.rejects(client.runTurn({ ...options, userPrompt: prompt }), /160ms.*waiting_model/);
  }
  await assert.rejects(client.runTurn({ ...options, userPrompt: 'tool-stall' }), /500ms.*waiting_tool/);
});

test('ACP reaps a timed-out initializer before respawning and waits for exit on close', async (t) => {
  const { client, pidFile, holdFile } = await acpFixture(t, { initializeTimeoutMs: 600 });
  await fs.writeFile(holdFile, 'hold');
  const opts = { bot: { id: 'test' }, userPrompt: 'unicode' };
  await assert.rejects(client.runTurn(opts), /ACP RPC timeout \(initialize\)/);
  const timedOutPid = Number(await fs.readFile(pidFile, 'utf8'));
  assert.throws(() => process.kill(timedOutPid, 0), { code: 'ESRCH' });
  await fs.unlink(holdFile);
  assert.equal((await client.runTurn(opts)).text, '中文 auto');
  const livePid = Number(await fs.readFile(pidFile, 'utf8'));
  assert.equal(process.kill(livePid, 0), true);
  await client.close();
  assert.throws(() => process.kill(livePid, 0), { code: 'ESRCH' });
});

test('ACP can find the Windows installer location without PATH', async (t) => {
  const { dir, remove } = await tempDir();
  t.after(remove);
  const bin = path.join(dir, 'agy', 'bin', 'agy.exe');
  await fs.mkdir(path.dirname(bin), { recursive: true });
  await fs.writeFile(bin, 'fixture');
  assert.equal(resolveAcpBinary({ LOCALAPPDATA: dir, PATH: '' }, 'win32'), bin);
});

test('local LLM flags mid-stream EOF and accepts either valid completion marker', async (t) => {
  let mode = 'truncated';
  const baseUrl = await listen(t, (_req, res) => {
    res.writeHead(200, { 'Content-Type': 'text/event-stream' });
    res.write('data: {"choices":[{"delta":{"content":"partial"}}]}\n\n');
    if (mode === 'finish') res.write('data: {"choices":[{"delta":{},"finish_reason":"stop"}]}');
    if (mode === 'done') {
      res.write('data: [DONE]\n\n');
      return; // Leave the TCP stream open to check that [DONE] ends the turn.
    }
    res.end();
  });
  const options = { bot: { model: 'local-model' }, userPrompt: 'hello', config: { baseUrl, preset: 'custom' } };
  await assert.rejects(runLocalTurn(options), /ended before a completion marker/);
  for (mode of ['finish', 'done']) {
    assert.equal((await runLocalTurn({ ...options, idleTimeoutMs: 1000 })).text, 'partial');
  }
});
