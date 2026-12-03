import assert from 'node:assert/strict';
import fs from 'node:fs/promises';
import os from 'node:os';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { Readable } from 'node:stream';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { startServer } from '../main.mjs';

async function setup(t, options = {}) {
  const dataDir = await fs.mkdtemp(path.join(os.tmpdir(), 'agy-phase2-'));
  const servers = [];
  t.after(async () => {
    for (const server of servers) await server.close();
    await fs.rm(dataDir, { recursive: true, force: true });
  });
  return {
    dataDir,
    async start() {
      const server = await startServer({ port: 0, dataDir, mockEngine: true, apiToken: '', ...options });
      servers.push(server);
      return server;
    },
  };
}

async function json(server, route, method = 'GET', body) {
  const res = await fetch(new URL(route, server.url), {
    method,
    headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  return { status: res.status, body: await res.json() };
}

const conversationsRoute = '/api/v2/conversations';
const conversationRoute = (id) => `${conversationsRoute}/${encodeURIComponent(id)}`;

async function createConversation(server, entityId, title) {
  const response = await json(server, conversationsRoute, 'POST', { entityId, title });
  assert.equal(response.status, 201);
  return response.body.conversation;
}

async function sendMessage(server, id, text, clientMsgId) {
  return json(server, `${conversationRoute(id)}/messages`, 'POST', { text, clientMsgId });
}

async function messages(server, id) {
  const response = await json(server, `${conversationRoute(id)}/messages`);
  assert.equal(response.status, 200);
  return response.body.messages;
}

async function eventually(check, description) {
  const deadline = Date.now() + 5000;
  do {
    const result = await check();
    if (result) return result;
    await delay(15);
  } while (Date.now() < deadline);
  assert.fail(`Timed out waiting for ${description}`);
}

async function waitForRun(server, runId, status = 'completed') {
  const run = await eventually(async () => {
    const { body } = await json(server, '/api/runs/recent');
    return body.runs.find((entry) => entry.runId === runId &&
      ['completed', 'cancelled', 'error'].includes(entry.status));
  }, `run ${runId}`);
  assert.equal(run.status, status);
}

async function fakeAcp(t, dataDir) {
  const script = path.join(dataDir, 'fake-acp.mjs');
  const logPath = path.join(dataDir, 'acp.jsonl');
  await fs.writeFile(logPath, '');
  await fs.writeFile(script, `
    import fs from 'node:fs';
    import path from 'node:path';
    import readline from 'node:readline';

    const dir = ${JSON.stringify(dataDir)};
    const log = (event) => fs.appendFileSync(${JSON.stringify(logPath)}, JSON.stringify(event) + '\\n');
    const send = (payload) => process.stdout.write(JSON.stringify({ jsonrpc: '2.0', ...payload }) + '\\n');
    let nextSession = 0;

    readline.createInterface({ input: process.stdin }).on('line', (line) => {
      const { id, method, params } = JSON.parse(line);
      if (method === 'initialize') {
        send({ id, result: { protocolVersion: 1, agentCapabilities: { loadSession: true } } });
      } else if (method === 'session/new') {
        const sessionId = 'phase2-session-' + ++nextSession;
        log({ method, sessionId, systemPrompt: params._meta?.antigravity?.systemPrompt?.append });
        send({ id, result: { sessionId } });
      } else if (method === 'session/prompt') {
        const { sessionId, prompt } = params;
        const text = prompt[0].text;
        log({ method, sessionId, text });
        const reply = () => {
          const result = text === 'delegate isolation'
            ? 'Dispatching.\\n<<<ACTION:DELEGATE {"tasks":[{"botId":"dev","brief":"isolated work"}]}>>>'
            : 'Reply to ' + text;
          send({ method: 'session/update', params: { sessionId, update: {
            sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: result },
          } } });
          send({ id, result: { stopReason: 'end_turn' } });
          log({ method: 'test/reply', sessionId, text });
        };
        if (text.startsWith('hold-')) {
          const gate = setInterval(() => {
            if (fs.existsSync(path.join(dir, text))) {
              clearInterval(gate);
              reply();
            }
          }, 10);
        } else {
          reply();
        }
      } else if (method === 'session/cancel') {
        log({ method, sessionId: params.sessionId });
      } else {
        send({ id, result: {} });
      }
    });
  `);
  const env = { AGY_BOT_ACP_BIN: process.execPath, AGY_BOT_ACP_ARGS: JSON.stringify([script]) };
  const previous = Object.fromEntries(Object.keys(env).map((key) => [key, process.env[key]]));
  Object.assign(process.env, env);
  t.after(() => {
    for (const [key, value] of Object.entries(previous)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  });
  async function log() {
    const data = await fs.readFile(logPath, 'utf8');
    return data.slice(0, data.lastIndexOf('\n') + 1).trim().split(/\r?\n/).filter(Boolean).map(JSON.parse);
  }
  return {
    log,
    waitFor: (method, match) => eventually(async () => (await log()).find((event) =>
      event.method === method && match(event)), method),
    release: (text) => fs.writeFile(path.join(dataDir, text), ''),
  };
}

test('startup migrates legacy entity IDs, messages, previews and ACP bindings for V1 and V2', async (t) => {
  const { dataDir, start } = await setup(t);
  const legacy = new DatabaseSync(path.join(dataDir, 'agy-bot.db'));
  legacy.exec(`
    CREATE TABLE bots (
      id TEXT PRIMARY KEY, kind TEXT, name TEXT, short TEXT, role TEXT, subtitle TEXT,
      color TEXT, bg1 TEXT, bg2 TEXT, pinned INTEGER, unread INTEGER, last_time TEXT, last_preview TEXT,
      engine TEXT, model TEXT, tone TEXT, sandbox INTEGER, skills_json TEXT, keywords TEXT,
      members_json TEXT, agy_conversation_id TEXT, custom INTEGER, sort_order INTEGER, created_at TEXT
    );
    CREATE TABLE messages (
      id TEXT PRIMARY KEY, thread_id TEXT, role TEXT, sender_id TEXT, type TEXT,
      text TEXT, meta_json TEXT, time TEXT, created_at TEXT
    );
    INSERT INTO bots (id, kind, name, short, pinned, unread, last_time, last_preview, created_at, agy_conversation_id)
    VALUES ('chief', 'chief', 'Chief', 'CH', 1, 3, '08:00', 'Legacy reply', '2026-01-01T00:00:00.000Z', 'legacy-acp'),
           ('dev', 'bot', 'Developer', 'DE', 0, 0, '', '', '2026-01-01T00:00:00.000Z', 'developer-acp');
    INSERT INTO messages (id, thread_id, role, sender_id, type, text, time, created_at)
    VALUES ('legacy-message', 'chief', 'bot', 'chief', 'text', 'Legacy reply', '08:00', '2026-01-02T00:00:00.000Z');
  `);
  legacy.close();

  const server = await start();
  server.db.setSetting('notifications', { webhookUrl: 'https://example.com/hooks/private-path', minRunMs: 120 });
  const snapshot = (await json(server, '/api/v2/bootstrap')).body;
  assert.equal(snapshot.notifications.minRunMs, 120);
  assert.match(snapshot.notifications.webhookUrl, /^https:\/\/example\.com\/.+$/);
  assert.equal(snapshot.notifications.webhookUrl.includes('private-path'), false);
  assert.deepEqual(snapshot.conversations.map(({ id, entityId, isDefault }) => [id, entityId, isDefault]),
    [['chief', 'chief', true], ['dev', 'dev', true]]);
  assert.equal(snapshot.conversations[0].unread, 3);
  assert.equal(snapshot.conversations[0].lastPreview, 'Legacy reply');
  assert.equal(snapshot.conversations[0].lastActivityAt, '2026-01-02T00:00:00.000Z');
  assert.equal(server.db.getConversationAcpSession('chief', 'chief'), 'legacy-acp');
  assert.equal(server.db.getConversationAcpSession('dev', 'dev'), 'developer-acp');
  assert.equal((await json(server, '/api/threads/chief/messages')).body.messages[0].id, 'legacy-message');
  assert.equal((await json(server, '/api/v2/conversations/chief/messages')).body.messages[0].id, 'legacy-message');
  const legacyRead = await json(server, '/api/threads/chief/read', 'POST');
  assert.equal(legacyRead.body.entity.unread, 0);
  assert.equal(server.db.getConversation('chief').unread, 0);
});

test('raw uploads stream images and text, enforce the byte limit and accept the returned attachment', async (t) => {
  const { dataDir, start } = await setup(t);
  const server = await start();
  async function upload(name, mimeType, chunks) {
    const res = await fetch(new URL('/api/uploads/raw', server.url), {
      method: 'POST',
      headers: { 'X-File-Name': encodeURIComponent(name), 'Content-Type': mimeType },
      body: Readable.from(chunks),
      duplex: 'half',
    });
    return { status: res.status, body: await res.json() };
  }

  const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aVZsAAAAASUVORK5CYII=', 'base64');
  const image = await upload('pixel.png', 'image/png', [png.subarray(0, 3), png.subarray(3)]);
  assert.equal(image.status, 201);
  assert.equal(image.body.attachment.kind, 'image');
  assert.equal(image.body.attachment.isText, false);
  assert.deepEqual(await fs.readFile(image.body.attachment.path), png);
  const text = await upload('说明.txt', 'text/plain; charset=UTF-8', [Buffer.from('first\n'), Buffer.from('第二行')]);
  assert.equal(text.status, 201);
  assert.equal(text.body.attachment.name, '说明.txt');
  assert.equal(text.body.attachment.kind, 'file');
  assert.equal(text.body.attachment.isText, true);
  assert.equal(await fs.readFile(text.body.attachment.path, 'utf8'), 'first\n第二行');

  const sent = await json(server, '/api/v2/conversations/chief/messages', 'POST', {
    attachments: [text.body.attachment, image.body.attachment],
  });
  assert.equal(sent.status, 202);
  assert.deepEqual(sent.body.userMessage.meta.attachments.map(({ id }) => id),
    [text.body.attachment.id, image.body.attachment.id]);

  const block = Buffer.alloc(1024 * 1024, 1);
  const atLimit = await upload('limit.bin', 'application/octet-stream', Array(8).fill(block));
  assert.equal(atLimit.status, 201);
  assert.equal(atLimit.body.attachment.size, 8 * 1024 * 1024);
  const dir = path.join(dataDir, 'uploads');
  const files = await fs.readdir(dir);
  assert.equal(files.length, 3);
  const tooLarge = await upload('large.bin', 'application/octet-stream', [...Array(8).fill(block), Buffer.of(1)]);
  assert.equal(tooLarge.status, 413);
  assert.equal((await upload('empty.txt', 'text/plain', [])).status, 400);
  assert.equal((await upload('fake.png', 'image/png', [Buffer.from('fake')])).status, 400);
  assert.deepEqual(await fs.readdir(dir), files);
});

test('V2 bootstrap and raw upload enforce the existing API token and origin guards', async (t) => {
  const { start } = await setup(t, { apiToken: 'phase2-test-token' });
  const server = await start();
  for (const [route, init] of [
    ['/api/v2/bootstrap', {}],
    ['/api/uploads/raw', { method: 'POST', body: 'data' }],
  ]) {
    const url = new URL(route, server.url);
    const unauthorized = await fetch(url, init);
    assert.equal(unauthorized.status, 401);
    await unauthorized.body.cancel();
    const forbidden = await fetch(url, {
      ...init,
      headers: { Authorization: 'Bearer phase2-test-token', Origin: 'https://example.com' },
    });
    assert.equal(forbidden.status, 403);
    await forbidden.body.cancel();
  }
});

test('conversations under one Chief run independently and serialize turns within each conversation', async (t) => {
  const { dataDir, start } = await setup(t, { mockEngine: false });
  const acp = await fakeAcp(t, dataDir);
  const server = await start();
  const a = await createConversation(server, 'chief', 'Research');
  const b = await createConversation(server, 'chief', 'Planning');
  const first = await sendMessage(server, a.id, 'hold-first');
  const pending = await acp.waitFor('session/prompt', ({ text }) => text === 'hold-first');
  const second = await sendMessage(server, a.id, 'second in research');
  const independent = await sendMessage(server, b.id, 'only in planning');
  assert.deepEqual([first.status, second.status, independent.status], [202, 202, 202]);
  await waitForRun(server, independent.body.runId);
  assert.equal((await acp.log()).some(({ text }) => text === 'second in research'), false);
  await acp.release('hold-first');
  await waitForRun(server, first.body.runId);
  await waitForRun(server, second.body.runId);
  const resumed = await acp.waitFor('session/prompt', ({ text }) => text === 'second in research');
  assert.equal(resumed.sessionId, pending.sessionId);

  const sessionA = server.db.getConversationAcpSession(a.id, 'chief');
  const sessionB = server.db.getConversationAcpSession(b.id, 'chief');
  assert.equal(sessionA, pending.sessionId);
  assert.ok(sessionB && sessionB !== sessionA);
  assert.equal(server.db.getConversationAcpSession('chief', 'chief'), null);
  assert.deepEqual((await messages(server, a.id)).map(({ text }) => text),
    ['hold-first', 'second in research', 'Reply to hold-first', 'Reply to second in research']);
  const planning = await messages(server, b.id);
  assert.deepEqual(planning.map(({ text }) => text), ['only in planning', 'Reply to only in planning']);

  const reset = await json(server, `${conversationRoute(a.id)}/reset`, 'POST');
  assert.equal(reset.status, 200);
  assert.equal(reset.body.conversation.revision, 2);
  assert.equal((await messages(server, a.id)).length, 4);
  assert.equal(server.db.getConversationAcpSession(a.id, 'chief'), null);
  const restarted = await sendMessage(server, a.id, 'after reset');
  await waitForRun(server, restarted.body.runId);
  assert.notEqual(server.db.getConversationAcpSession(a.id, 'chief'), sessionA);
  const cleared = await json(server, `${conversationRoute(a.id)}/clear`, 'POST');
  assert.equal(cleared.body.conversation.lastPreview, '');
  assert.equal(cleared.body.conversation.revision, 3);
  assert.deepEqual(await messages(server, a.id), []);
  assert.equal(server.db.getConversationAcpSession(a.id, 'chief'), null);
  assert.deepEqual(await messages(server, b.id), planning);
  assert.equal(server.db.getConversationAcpSession(b.id, 'chief'), sessionB);
});

test('group replies and Chief delegation keep specialist private history and ACP context isolated', async (t) => {
  const { dataDir, start } = await setup(t, { mockEngine: false });
  const acp = await fakeAcp(t, dataDir);
  const server = await start();
  const dev = await json(server, '/api/bots', 'POST', { id: 'dev', name: 'Developer' });
  assert.equal(dev.status, 201);
  const group = await json(server, '/api/groups', 'POST', { id: 'team', name: 'Team', members: ['dev'] });
  assert.equal(group.status, 201);
  const created = (await json(server, conversationsRoute)).body.conversations;
  assert.ok(created.find(({ id, isDefault }) => id === 'dev' && isDefault));
  assert.ok(created.find(({ id, isDefault }) => id === 'team' && isDefault));
  const chief = await createConversation(server, 'chief', 'Delegation');

  const first = await sendMessage(server, 'dev', 'my private task');
  await waitForRun(server, first.body.runId);
  const privateHistory = await messages(server, 'dev');
  const privateSession = server.db.getConversationAcpSession('dev', 'dev');

  const inGroup = await sendMessage(server, 'team', '@dev group question');
  await waitForRun(server, inGroup.body.runId);
  const delegated = await sendMessage(server, chief.id, 'delegate isolation');
  await waitForRun(server, delegated.body.runId);
  const groupSession = server.db.getConversationAcpSession('team', 'dev');
  const delegatedSession = server.db.getConversationAcpSession(chief.id, 'dev');
  const chiefSession = server.db.getConversationAcpSession(chief.id, 'chief');
  assert.ok([privateSession, groupSession, delegatedSession, chiefSession].every(Boolean));
  assert.equal(new Set([privateSession, groupSession, delegatedSession, chiefSession]).size, 4);
  assert.equal(server.db.getEntity('dev').agyConversationId, privateSession);
  assert.deepEqual(await messages(server, 'dev'), privateHistory);
  assert.deepEqual((await messages(server, 'team')).map(({ text }) => text),
    ['@dev group question', 'Reply to @dev group question']);
  assert.ok((await messages(server, chief.id)).some((message) => message.meta?.fromDispatch && message.senderId === 'dev'));
  assert.equal((await acp.waitFor('session/prompt', ({ text }) => text.includes('[Dispatched from Chief]'))).sessionId,
    delegatedSession);
  assert.equal((await acp.waitFor('session/prompt', ({ text }) => text.includes('Synthesize the parallel'))).sessionId,
    chiefSession);
  assert.equal((await acp.log()).some(({ systemPrompt }) => systemPrompt?.includes('my private task')), false);

  const shared = await sendMessage(server, 'team', 'hold-shared');
  await acp.waitFor('session/prompt', ({ text }) => text === 'hold-shared');
  assert.equal((await json(server, '/api/bots/dev', 'DELETE')).status, 200);
  await waitForRun(server, shared.body.runId, 'cancelled');
  await acp.waitFor('session/cancel', ({ sessionId }) => sessionId === groupSession);
  await acp.release('hold-shared');
  await acp.waitFor('test/reply', ({ text }) => text === 'hold-shared');
  assert.deepEqual((await messages(server, 'team')).map(({ text }) => text),
    ['@dev group question', 'Reply to @dev group question', 'hold-shared']);
  assert.equal(server.db.getConversationAcpSession('team', 'dev'), null);
  assert.equal(server.db.getConversationAcpSession(chief.id, 'dev'), null);
  assert.equal(server.db.getConversationAcpSession(chief.id, 'chief'), chiefSession);
});

test('clear, reset and deletion cancel active turns and reject stale replies and ACP bindings', async (t) => {
  const { dataDir, start } = await setup(t, { mockEngine: false });
  const acp = await fakeAcp(t, dataDir);
  const server = await start();
  assert.equal((await json(server, '/api/bots', 'POST', { id: 'dev', name: 'Developer' })).status, 201);

  for (const action of ['clear', 'reset', 'delete']) {
    const conversation = await createConversation(server, 'dev');
    const route = conversationRoute(conversation.id);
    const text = `hold-${action}`;
    const sent = await sendMessage(server, conversation.id, text);
    const prompt = await acp.waitFor('session/prompt', (event) => event.text === text);
    const mutation = action === 'delete'
      ? await json(server, route, 'DELETE')
      : await json(server, `${route}/${action}`, 'POST');
    assert.equal(mutation.status, 200);
    await waitForRun(server, sent.body.runId, 'cancelled');
    await acp.waitFor('session/cancel', ({ sessionId }) => sessionId === prompt.sessionId);
    await acp.release(text);
    await acp.waitFor('test/reply', (event) => event.text === text);
    assert.equal(server.db.getConversationAcpSession(conversation.id, 'dev'), null);
    if (action === 'delete') {
      assert.equal((await json(server, `${route}/messages`)).status, 404);
      assert.deepEqual(server.db.getMessages(conversation.id), []);
    } else {
      assert.deepEqual((await messages(server, conversation.id)).map(({ text: content }) => content),
        action === 'reset' ? [text] : []);
    }
  }

  const defaultRun = await sendMessage(server, 'dev', 'hold-default');
  await acp.waitFor('session/prompt', ({ text }) => text === 'hold-default');
  // Invalidate directly in SQLite-backed storage so the run receives no abort signal until its own revision check.
  const { replacementConversation } = server.db.deleteConversation('dev');
  assert.equal(replacementConversation.id, 'dev');
  assert.equal(replacementConversation.revision, 2);
  await acp.release('hold-default');
  await waitForRun(server, defaultRun.body.runId, 'cancelled');
  assert.deepEqual(await messages(server, 'dev'), []);
  assert.equal(server.db.getConversationAcpSession('dev', 'dev'), null);

  const other = await createConversation(server, 'dev');
  const botRun = await sendMessage(server, other.id, 'hold-bot-delete');
  const prompt = await acp.waitFor('session/prompt', ({ text }) => text === 'hold-bot-delete');
  assert.equal((await json(server, '/api/bots/dev', 'DELETE')).status, 200);
  await waitForRun(server, botRun.body.runId, 'cancelled');
  await acp.waitFor('session/cancel', ({ sessionId }) => sessionId === prompt.sessionId);
  await acp.release('hold-bot-delete');
  await acp.waitFor('test/reply', ({ text }) => text === 'hold-bot-delete');
  assert.deepEqual(server.db.getMessages(other.id), []);
  assert.equal(server.db.getConversationAcpSession(other.id, 'dev'), null);
});

test('titles, pins, search, message cursors and default replacement are visible through V2 and SSE replay', async (t) => {
  const { start } = await setup(t);
  const server = await start();
  const bot = await json(server, '/api/bots', 'POST', { id: 'lab', name: 'Lab', role: 'Lab' });
  assert.equal(bot.status, 201);
  const cursor = (await json(server, '/api/v2/bootstrap')).body.latestEventId;
  const auto = await createConversation(server, 'lab');
  const user = await createConversation(server, 'lab', '  My Draft  ');
  assert.equal(auto.title, 'New Chat');
  assert.equal(auto.titleSource, 'default');
  assert.equal(user.title, 'My Draft');
  assert.equal(user.titleSource, 'user');
  const first = await sendMessage(server, auto.id, '  ÉCLAIR 1234567890123456789012345678901234567890\nIgnored line  ');
  await waitForRun(server, first.body.runId);
  const search = await json(server, `${conversationsRoute}?entityId=lab&q=${encodeURIComponent('éclair')}`);
  assert.deepEqual(search.body.conversations.map(({ id, title, titleSource }) => [id, title, titleSource]),
    [[auto.id, 'ÉCLAIR 12345678901234567890123456789', 'auto']]);

  const renamed = await json(server, conversationRoute(auto.id), 'PATCH', { title: '  Manual label  ' });
  assert.equal(renamed.body.conversation.titleSource, 'user');
  assert.equal(renamed.body.conversation.title, 'Manual label');
  const second = await sendMessage(server, auto.id, 'Needle_100%');
  await waitForRun(server, second.body.runId);
  const sentToNamed = await sendMessage(server, user.id, 'More recent');
  await waitForRun(server, sentToNamed.body.runId);
  const previewSearch = await json(server, `${conversationsRoute}?q=${encodeURIComponent('needle_100%')}`);
  assert.deepEqual(previewSearch.body.conversations.map(({ id, title }) => [id, title]), [[auto.id, 'Manual label']]);
  assert.deepEqual((await json(server, `${conversationsRoute}?q=%25%25`)).body.conversations, []);

  const firstInRoster = async () => (await json(server, `${conversationsRoute}?entityId=lab&limit=1`)).body.conversations[0];
  assert.equal((await firstInRoster()).id, user.id);
  await json(server, conversationRoute(auto.id), 'PATCH', { pinned: true });
  assert.equal((await firstInRoster()).id, auto.id);
  await json(server, conversationRoute(auto.id), 'PATCH', { pinned: false });
  assert.equal((await firstInRoster()).id, user.id);
  assert.equal((await json(server, `${conversationsRoute}?limit=0`)).status, 400);

  const route = `${conversationRoute(auto.id)}/messages`;
  const latest = (await json(server, `${route}?limit=1`)).body;
  assert.equal(latest.conversationId, auto.id);
  assert.equal(latest.threadId, auto.id);
  assert.equal(latest.hasMore, true);
  assert.equal(latest.nextCursor, latest.messages[0].id);
  const previous = (await json(server, `${route}?limit=1&before=${latest.nextCursor}`)).body;
  assert.equal(previous.messages[0].id, second.body.userMessage.id);

  await json(server, conversationRoute('lab'), 'PATCH', { pinned: true });
  const read = await json(server, `${conversationRoute('lab')}/read`, 'POST');
  assert.equal(read.body.conversation.unread, 0);
  assert.equal(server.db.getEntity('lab').unread, 0);
  assert.equal(server.db.getEntity('lab').pinned, true);
  const deleted = await json(server, conversationRoute('lab'), 'DELETE');
  assert.equal(deleted.status, 200);
  assert.equal(deleted.body.replacementConversation.id, 'lab');
  assert.equal(deleted.body.replacementConversation.isDefault, true);
  assert.equal(deleted.body.replacementConversation.title, 'Lab');
  assert.deepEqual((await json(server, '/api/threads/lab/messages')).body.messages, []);
  assert.equal((await messages(server, auto.id)).length, 4);
  assert.deepEqual((await json(server, conversationRoute(user.id), 'DELETE')).body,
    { ok: true, id: user.id, replacementConversation: null });

  const res = await fetch(new URL('/api/events', server.url), {
    headers: { 'Last-Event-ID': cursor },
    signal: AbortSignal.timeout(5000),
  });
  const reader = res.body.pipeThrough(new TextDecoderStream()).getReader();
  try {
    let replay = '';
    while (!replay.includes(`"id":"${user.id}","entityId":"lab","replacementConversation":null`)) {
      const { done, value } = await reader.read();
      assert.equal(done, false);
      replay += value;
    }
    const frames = replay.trim().split('\n\n').map((frame) => ({
      event: /^event: (.+)$/m.exec(frame)?.[1],
      data: JSON.parse(/^data: (.+)$/m.exec(frame)[1]),
    }));
    assert.ok(frames.some(({ event, data }) =>
      event === 'conversation_created' && data.conversation.id === auto.id));
    assert.ok(frames.some(({ event, data }) =>
      event === 'conversation_updated' && data.conversation.id === auto.id && data.conversation.titleSource === 'auto'));
    const deletedIndex = frames.findIndex(({ event, data }) => event === 'conversation_deleted' && data.id === 'lab');
    assert.ok(deletedIndex >= 0);
    assert.deepEqual(frames[deletedIndex].data.replacementConversation, deleted.body.replacementConversation);
    assert.deepEqual(frames[deletedIndex + 1], {
      event: 'conversation_created', data: { conversation: deleted.body.replacementConversation },
    });
  } finally {
    await reader.cancel();
  }
});

test('clientMsgId retries are scoped, atomic, expire and survive a fresh server instance', async (t) => {
  const { dataDir, start } = await setup(t);
  let server = await start();
  const a = await createConversation(server, 'chief');
  const b = await createConversation(server, 'chief');
  assert.equal((await sendMessage(server, a.id, 'invalid identifier', String.fromCharCode(0xd800))).status, 400);
  const [first, retry] = await Promise.all([
    sendMessage(server, a.id, 'same submission', 'same-id'),
    sendMessage(server, a.id, 'same submission', 'same-id'),
  ]);
  assert.equal(first.status, 202);
  assert.deepEqual(retry, first);
  const independent = await sendMessage(server, b.id, 'independent submission', 'same-id');
  assert.notEqual(independent.body.runId, first.body.runId);
  await waitForRun(server, first.body.runId);
  await waitForRun(server, independent.body.runId);
  assert.equal((await messages(server, a.id)).filter(({ role }) => role === 'user').length, 1);

  const clear = await sendMessage(server, b.id, '/reset', 'clear-id');
  assert.equal(clear.status, 200);
  assert.equal(clear.body.cleared, true);
  assert.equal(clear.body.conversationId, b.id);
  await server.close();
  server = await start();
  assert.deepEqual(await sendMessage(server, a.id, 'ignored retry body', 'same-id'), first);
  assert.deepEqual(await sendMessage(server, b.id, '/reset', 'clear-id'), clear);
  assert.equal(server.db.getConversation(b.id).revision, clear.body.conversation.revision);
  assert.equal((await messages(server, a.id)).filter(({ role }) => role === 'user').length, 1);
  assert.deepEqual((await json(server, '/api/v2/bootstrap')).body.activeRuns, []);

  const storage = new DatabaseSync(path.join(dataDir, 'agy-bot.db'));
  try {
    storage.prepare('UPDATE client_message_dedup SET created_at = ? WHERE dedup_key = ?')
      .run(Date.now() - 601_000, `${a.id}:same-id`);
    const expired = await sendMessage(server, a.id, 'new after expiry', 'same-id');
    assert.equal(expired.status, 202);
    assert.notEqual(expired.body.runId, first.body.runId);
    assert.equal((await messages(server, a.id)).filter(({ role }) => role === 'user').length, 2);
  } finally {
    storage.close();
  }
});
