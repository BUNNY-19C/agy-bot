import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';
import { INITIAL_BOTS, writeBotPromptFile } from './prompts.mjs';

const CUSTOM_BOT_PALETTES = [
  ['#10B981', '#133A2E', '#0A211A'],
  ['#F472B6', '#461C36', '#291020'],
  ['#60A5FA', '#1B365D', '#0E1E36'],
  ['#F59E0B', '#422C10', '#271908'],
  ['#A78BFA', '#2E1F4F', '#1B1130'],
  ['#2DD4BF', '#153A39', '#0B2222'],
];
const CLIENT_MESSAGE_TTL_MS = 10 * 60_000;

export function resolveDataDir() {
  return (
    process.env.AGY_BOT_DATA_DIR ||
    process.env.ANTIGRAVITY_EXECUTABLE_DATA_DIR ||
    path.join(os.homedir(), '.gemini', 'antigravity', 'sidecar_data', 'agy-bot', 'client', 'data')
  );
}

export function normalizeEngineKind(raw) {
  const clean = String(raw || '').trim().toLowerCase();
  if (clean === 'local' || clean === 'omlx' || clean === 'lmstudio' || clean === 'ollama') {
    return 'local';
  }
  return 'acp';
}

function nowHHMM(date = new Date()) {
  const hh = String(date.getHours()).padStart(2, '0');
  const mm = String(date.getMinutes()).padStart(2, '0');
  return `${hh}:${mm}`;
}

function safeParseJson(raw, fallback) {
  if (raw == null || raw === '') return fallback;
  if (typeof raw !== 'string') return raw;
  try {
    return JSON.parse(raw);
  } catch {
    return fallback;
  }
}

function toIntBool(val, defaultVal = 0) {
  if (val === undefined || val === null) return defaultVal;
  return val ? 1 : 0;
}

function formatPreview(text, maxLen = 64) {
  const singleLine = String(text || '')
    .replace(/\s+/g, ' ')
    .trim();
  if (singleLine.length <= maxLen) return singleLine;
  return `${singleLine.slice(0, maxLen - 1)}…`;
}

const AUTO_GROUP_SUBTITLE_RE = /^\d+\s*(members?|位成员)$/i;

function isAutoOrEmptyGroupSubtitle(subtitle) {
  const clean = String(subtitle || '').trim();
  return !clean || AUTO_GROUP_SUBTITLE_RE.test(clean);
}

function makeShortLabel(name, explicitShort = '') {
  const cleanShort = String(explicitShort || '').trim();
  if (cleanShort) return cleanShort.slice(0, 2);
  const cleanName = String(name || '').trim();
  if (!cleanName) return 'BT';
  if (/^[A-Za-z0-9]/.test(cleanName)) {
    const words = cleanName.split(/\s+/).filter(Boolean);
    if (words.length >= 2) {
      return (words[0][0] + words[1][0]).toUpperCase();
    }
    return cleanName.slice(0, 2).toUpperCase();
  }
  return cleanName.slice(0, 2);
}

function rowToEntity(row) {
  if (!row) return null;
  return {
    id: row.id,
    kind: row.kind,
    name: row.name,
    short: row.short,
    role: row.role || '',
    subtitle: row.subtitle || '',
    color: row.color || '#5EB5F7',
    bg1: row.bg1 || '#1E3A5F',
    bg2: row.bg2 || '#0F223A',
    avatarUrl: row.avatar_url || '',
    pinned: Boolean(row.pinned),
    unread: Number(row.unread || 0),
    lastTime: row.last_time || '',
    lastPreview: row.last_preview || '',
    engine: normalizeEngineKind(row.engine),
    model: row.model || 'gemini-4-hydrogen-high',
    tone: row.tone || '',
    sandbox: Boolean(row.sandbox),
    skills: safeParseJson(row.skills_json, []),
    keywords: row.keywords || '',
    members: safeParseJson(row.members_json, []),
    agyConversationId: row.agy_conversation_id || null,
    custom: Boolean(row.custom),
    createdAt: row.created_at,
  };
}

function rowToConversation(row) {
  if (!row) return null;
  return {
    id: row.id,
    entityId: row.entity_id,
    title: row.title,
    titleSource: row.title_source,
    pinned: Boolean(row.pinned),
    unread: row.unread,
    lastTime: row.last_time,
    lastPreview: row.last_preview,
    lastActivityAt: row.last_activity_at,
    revision: row.revision,
    isDefault: Boolean(row.is_default),
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

function rowToMessage(row) {
  if (!row) return null;
  return {
    id: row.id,
    threadId: row.thread_id,
    role: row.role,
    senderId: row.sender_id || null,
    type: row.type || 'text',
    text: row.text ?? '',
    meta: safeParseJson(row.meta_json, null),
    time: row.time || '',
    createdAt: row.created_at,
  };
}

function rowToDispatchRun(row) {
  if (!row) return null;
  return {
    id: row.id,
    threadId: row.thread_id,
    botId: row.bot_id || null,
    status: row.status,
    summary: row.summary || '',
    tasks: safeParseJson(row.tasks_json, []),
    error: row.error || null,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

export function createDatabase(dataDir = resolveDataDir()) {
  fs.mkdirSync(dataDir, { recursive: true });
  const dbPath = path.join(dataDir, 'agy-bot.db');
  const db = new DatabaseSync(dbPath);
  db.function('casefold', { deterministic: true }, (value) => String(value).toLowerCase());

  let commitEffects = null;
  function transaction(operation) {
    if (commitEffects) return operation();
    db.exec('BEGIN IMMEDIATE');
    const effects = [];
    commitEffects = effects;
    let result;
    try {
      result = operation();
      db.exec('COMMIT');
    } catch (err) {
      db.exec('ROLLBACK');
      throw err;
    } finally {
      commitEffects = null;
    }
    for (const effect of effects) effect();
    return result;
  }

  function afterCommit(effect) {
    if (commitEffects) commitEffects.push(effect);
    else effect();
  }

  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA synchronous = NORMAL;
    PRAGMA busy_timeout = 5000;
    PRAGMA foreign_keys = ON;

    CREATE TABLE IF NOT EXISTS bots (
      id TEXT PRIMARY KEY,
      kind TEXT NOT NULL DEFAULT 'bot',
      name TEXT NOT NULL,
      short TEXT NOT NULL,
      role TEXT NOT NULL DEFAULT '',
      subtitle TEXT NOT NULL DEFAULT '',
      color TEXT NOT NULL DEFAULT '#5EB5F7',
      bg1 TEXT NOT NULL DEFAULT '#1E3A5F',
      bg2 TEXT NOT NULL DEFAULT '#0F223A',
      avatar_url TEXT NOT NULL DEFAULT '',
      pinned INTEGER NOT NULL DEFAULT 0,
      unread INTEGER NOT NULL DEFAULT 0,
      last_time TEXT NOT NULL DEFAULT '',
      last_preview TEXT NOT NULL DEFAULT '',
      engine TEXT NOT NULL DEFAULT 'acp',
      model TEXT NOT NULL DEFAULT 'gemini-4-hydrogen-high',
      tone TEXT NOT NULL DEFAULT '',
      sandbox INTEGER NOT NULL DEFAULT 1,
      skills_json TEXT NOT NULL DEFAULT '[]',
      keywords TEXT NOT NULL DEFAULT '',
      members_json TEXT NOT NULL DEFAULT '[]',
      agy_conversation_id TEXT,
      custom INTEGER NOT NULL DEFAULT 0,
      sort_order INTEGER NOT NULL DEFAULT 100,
      created_at TEXT NOT NULL
    );

    CREATE TABLE IF NOT EXISTS messages (
      id TEXT PRIMARY KEY,
      thread_id TEXT NOT NULL,
      role TEXT NOT NULL,
      sender_id TEXT,
      type TEXT NOT NULL DEFAULT 'text',
      text TEXT NOT NULL DEFAULT '',
      meta_json TEXT,
      time TEXT NOT NULL DEFAULT '',
      created_at TEXT NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_messages_thread_created
      ON messages (thread_id, created_at);

    -- SQLite includes rowid as the trailing key in this index.
    CREATE INDEX IF NOT EXISTS idx_messages_thread_seq ON messages (thread_id);

    CREATE TABLE IF NOT EXISTS runs (
      id TEXT PRIMARY KEY,
      thread_id TEXT NOT NULL,
      thread_name TEXT NOT NULL,
      bot_id TEXT NOT NULL,
      bot_name TEXT NOT NULL,
      status TEXT NOT NULL,
      started_at INTEGER NOT NULL,
      updated_at INTEGER NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_runs_recent ON runs (updated_at DESC);

    CREATE TABLE IF NOT EXISTS dispatch_runs (
      id TEXT PRIMARY KEY,
      thread_id TEXT NOT NULL,
      bot_id TEXT,
      status TEXT NOT NULL,
      summary TEXT NOT NULL DEFAULT '',
      tasks_json TEXT NOT NULL DEFAULT '[]',
      error TEXT,
      created_at TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );

    CREATE INDEX IF NOT EXISTS idx_dispatch_runs_thread
      ON dispatch_runs (thread_id, created_at DESC);

    CREATE TABLE IF NOT EXISTS app_settings (
      key TEXT PRIMARY KEY,
      value_json TEXT NOT NULL,
      updated_at TEXT NOT NULL
    );
  `);

  const botCols = db.prepare('PRAGMA table_info(bots)').all();
  if (!botCols.some((c) => c.name === 'avatar_url')) {
    db.exec("ALTER TABLE bots ADD COLUMN avatar_url TEXT NOT NULL DEFAULT ''");
  }

  // Heal stale auto-generated group role/subtitle counts on startup (preserving custom descriptions).
  const existingGroups = db.prepare("SELECT id, role, subtitle, members_json FROM bots WHERE kind = 'group'").all();
  for (const grpRow of existingGroups) {
    const members = safeParseJson(grpRow.members_json, []);
    const countLabel = `${Array.isArray(members) ? members.length : 0} members`;
    const nextRole = isAutoOrEmptyGroupSubtitle(grpRow.role) ? countLabel : grpRow.role;
    const nextSubtitle = isAutoOrEmptyGroupSubtitle(grpRow.subtitle) ? countLabel : grpRow.subtitle;
    if (nextRole !== grpRow.role || nextSubtitle !== grpRow.subtitle) {
      db.prepare('UPDATE bots SET role = ?, subtitle = ? WHERE id = ?').run(nextRole, nextSubtitle, grpRow.id);
    }
  }

  const stmtCountBots = db.prepare('SELECT COUNT(*) AS cnt FROM bots');
  const stmtListEntities = db.prepare(`
    SELECT * FROM bots
    ORDER BY
      pinned DESC,
      CASE kind WHEN 'chief' THEN 0 WHEN 'bot' THEN 1 ELSE 2 END ASC,
      sort_order ASC,
      created_at ASC
  `);
  const stmtGetEntity = db.prepare('SELECT * FROM bots WHERE id = ?');
  const stmtInsertBot = db.prepare(`
    INSERT INTO bots (
      id, kind, name, short, role, subtitle, color, bg1, bg2, avatar_url,
      pinned, unread, last_time, last_preview, engine, model, tone,
      sandbox, skills_json, keywords, members_json, agy_conversation_id,
      custom, sort_order, created_at
    ) VALUES (
      ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
      ?, ?, ?, ?, ?, ?, ?,
      ?, ?, ?, ?, ?,
      ?, ?, ?
    )
  `);
  const stmtDeleteBot = db.prepare('DELETE FROM bots WHERE id = ?');
  const stmtDeleteThreadMessages = db.prepare('DELETE FROM messages WHERE thread_id = ?');

  const stmtInsertMessage = db.prepare(`
    INSERT INTO messages (id, thread_id, role, sender_id, type, text, meta_json, time, created_at)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
  `);
  const stmtGetMessage = db.prepare('SELECT * FROM messages WHERE id = ?');
  const stmtMessagePage = db.prepare(`
    SELECT * FROM messages WHERE thread_id = ? ORDER BY rowid DESC LIMIT ?
  `);
  const stmtEarlierMessages = db.prepare(`
    SELECT * FROM messages
    WHERE thread_id = ? AND rowid < (SELECT rowid FROM messages WHERE id = ? AND thread_id = ?)
    ORDER BY rowid DESC LIMIT ?
  `);
  // Accepted user messages can sit ahead of replies while a conversation is queued.
  const stmtTurnHistory = db.prepare(`
    SELECT * FROM messages WHERE thread_id = ? AND
      (role != 'user' OR rowid < (SELECT rowid + ? FROM messages WHERE id = ?))
    ORDER BY rowid DESC LIMIT ?
  `);

  const stmtInsertDispatchRun = db.prepare(`
    INSERT INTO dispatch_runs (id, thread_id, bot_id, status, summary, tasks_json, error, created_at, updated_at)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
  `);
  const stmtGetDispatchRun = db.prepare('SELECT * FROM dispatch_runs WHERE id = ?');

  const stmtSaveRun = db.prepare(`
    INSERT INTO runs (id, thread_id, thread_name, bot_id, bot_name, status, started_at, updated_at)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
    ON CONFLICT(id) DO UPDATE SET bot_id = excluded.bot_id, bot_name = excluded.bot_name,
      status = excluded.status, updated_at = excluded.updated_at
  `);
  const stmtRecentRuns = db.prepare(`
    SELECT id AS runId, thread_id AS threadId, thread_name AS threadName, bot_id AS botId,
      bot_name AS botName, status, started_at AS startedAt, updated_at AS updatedAt
    FROM runs ORDER BY updated_at DESC, rowid DESC LIMIT ?
  `);

  const stmtGetSetting = db.prepare('SELECT value_json FROM app_settings WHERE key = ?');
  const stmtSetSetting = db.prepare(`
    INSERT INTO app_settings (key, value_json, updated_at)
    VALUES (?, ?, ?)
    ON CONFLICT(key) DO UPDATE SET
      value_json = excluded.value_json,
      updated_at = excluded.updated_at
  `);

  function seedIfEmpty() {
    const row = stmtCountBots.get();
    if (Number(row?.cnt || 0) > 0) return;

    const baseTime = Date.now() - 60_000;
    let msgOffset = 0;

    transaction(() => {
      INITIAL_BOTS.forEach((bot, idx) => {
        const createdAt = new Date(baseTime + idx * 1000).toISOString();
        stmtInsertBot.run(
          bot.id,
          bot.kind || 'bot',
          bot.name,
          makeShortLabel(bot.name, bot.short),
          bot.role || '',
          bot.subtitle || '',
          bot.color || '#5EB5F7',
          bot.bg1 || '#1E3A5F',
          bot.bg2 || '#0F223A',
          String(bot.avatarUrl || '').trim(),
          toIntBool(bot.pinned, 0),
          Number(bot.unread || 0),
          bot.lastTime || nowHHMM(),
          bot.lastPreview || '',
          normalizeEngineKind(bot.engine),
          bot.model || 'gemini-4-neon-high',
          bot.tone || '',
          toIntBool(bot.sandbox, 1),
          JSON.stringify(Array.isArray(bot.skills) ? bot.skills : []),
          bot.keywords || '',
          JSON.stringify(Array.isArray(bot.members) ? bot.members : []),
          bot.agyConversationId || null,
          toIntBool(bot.custom, 0),
          idx,
          createdAt
        );

        const seedMsgs = Array.isArray(bot.messages) ? bot.messages : [];
        seedMsgs.forEach((m) => {
          msgOffset += 1;
          const mCreatedAt = new Date(baseTime + msgOffset * 1000).toISOString();
          stmtInsertMessage.run(
            m.id || `seed_${bot.id}_${msgOffset}`,
            bot.id,
            m.role || 'bot',
            m.senderId ?? (m.role === 'user' ? null : bot.id),
            m.type || 'text',
            m.text || '',
            m.meta ? JSON.stringify(m.meta) : null,
            m.time || bot.lastTime || nowHHMM(),
            mCreatedAt
          );
        });
      });
    });

    for (const bot of INITIAL_BOTS) {
      if (bot.kind !== 'group') {
        try {
          writeBotPromptFile(dataDir, bot);
        } catch {
          // Best-effort prompt snapshot during seed
        }
      }
    }
  }

  transaction(() => {
    db.exec(`
      CREATE TABLE IF NOT EXISTS conversations (
        id TEXT PRIMARY KEY,
        entity_id TEXT NOT NULL REFERENCES bots(id) ON DELETE CASCADE,
        title TEXT NOT NULL DEFAULT '',
        title_source TEXT NOT NULL DEFAULT 'default',
        pinned INTEGER NOT NULL DEFAULT 0,
        unread INTEGER NOT NULL DEFAULT 0,
        last_time TEXT NOT NULL DEFAULT '',
        last_preview TEXT NOT NULL DEFAULT '',
        last_activity_at TEXT NOT NULL,
        revision INTEGER NOT NULL DEFAULT 1,
        is_default INTEGER NOT NULL DEFAULT 0,
        created_at TEXT NOT NULL,
        updated_at TEXT NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_conversations_entity_activity
        ON conversations (entity_id, pinned DESC, last_activity_at DESC);
      CREATE INDEX IF NOT EXISTS idx_conversations_activity
        ON conversations (pinned DESC, last_activity_at DESC);

      CREATE TABLE IF NOT EXISTS conversation_acp_sessions (
        conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
        bot_id TEXT NOT NULL REFERENCES bots(id) ON DELETE CASCADE,
        agy_conversation_id TEXT NOT NULL,
        updated_at TEXT NOT NULL,
        PRIMARY KEY (conversation_id, bot_id)
      );

      CREATE TABLE IF NOT EXISTS client_message_dedup (
        dedup_key TEXT PRIMARY KEY,
        status_code INTEGER NOT NULL,
        response_json TEXT NOT NULL,
        created_at INTEGER NOT NULL
      );
    `);
    seedIfEmpty();
    for (const entity of listEntities()) ensureDefaultConversation(entity);
  });

  function getSetting(key, fallback = null) {
    if (!key) return fallback;
    const row = stmtGetSetting.get(String(key));
    if (!row) return fallback;
    return safeParseJson(row.value_json, fallback);
  }

  function setSetting(key, value) {
    if (!key) throw new Error('Setting key is required');
    const nowIso = new Date().toISOString();
    stmtSetSetting.run(String(key), JSON.stringify(value ?? null), nowIso);
    return getSetting(key);
  }

  function listEntities() {
    return stmtListEntities.all().map(rowToEntity);
  }

  function getEntity(id) {
    if (!id) return null;
    return rowToEntity(stmtGetEntity.get(String(id)));
  }

  function getConversation(id) {
    if (!id) return null;
    return rowToConversation(db.prepare('SELECT * FROM conversations WHERE id = ?').get(String(id)));
  }

  function ensureDefaultConversation(entity, replacementRevision) {
    const existing = getConversation(entity.id);
    if (existing) {
      if (existing.entityId !== entity.id) throw new Error('Conversation ID already in use');
      return existing;
    }
    const now = new Date().toISOString();
    const isReplacement = replacementRevision !== undefined;
    const createdAt = isReplacement ? now : entity.createdAt;
    const activity = db.prepare('SELECT MAX(created_at) AS latest FROM messages WHERE thread_id = ?')
      .get(entity.id).latest || createdAt;
    db.prepare(`
      INSERT INTO conversations (
        id, entity_id, title, pinned, unread, last_time, last_preview,
        last_activity_at, revision, is_default, created_at, updated_at
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)
    `).run(entity.id, entity.id, entity.name, toIntBool(entity.pinned), isReplacement ? 0 : entity.unread,
      isReplacement ? '' : entity.lastTime, isReplacement ? '' : entity.lastPreview,
      activity, replacementRevision ?? 1, createdAt, activity);
    if (!isReplacement && entity.kind !== 'group' && entity.agyConversationId) {
      setConversationAcpSession(entity.id, entity.id, entity.agyConversationId);
    }
    return getConversation(entity.id);
  }

  function listConversations({ entityId = null, q = '', limit = 50 } = {}) {
    const search = String(q ?? '').trim().toLowerCase();
    const count = Math.max(1, Math.min(200, Math.trunc(Number(limit)) || 50));
    return db.prepare(`
      SELECT * FROM conversations
      WHERE (? IS NULL OR entity_id = ?)
        AND (? = '' OR instr(casefold(title), ?) > 0 OR instr(casefold(last_preview), ?) > 0)
      ORDER BY pinned DESC, last_activity_at DESC, rowid DESC LIMIT ?
    `).all(entityId, entityId, search, search, search, count).map(rowToConversation);
  }

  function getEntityConversationIds(entityId) {
    return db.prepare('SELECT id FROM conversations WHERE entity_id = ?').all(entityId).map(({ id }) => id);
  }

  function createConversation({ entityId, title, isDefault = false }) {
    const entity = getEntity(entityId);
    if (!entity) return null;
    if (isDefault) return ensureDefaultConversation(entity);
    const id = `conv_${crypto.randomUUID()}`;
    const now = new Date().toISOString();
    const cleanTitle = String(title ?? '').trim();
    const placeholder = getSetting('ui_lang') === 'zh' ? '新对话' : 'New Chat';
    db.prepare(`
      INSERT INTO conversations (id, entity_id, title, title_source, last_activity_at, created_at, updated_at)
      VALUES (?, ?, ?, ?, ?, ?, ?)
    `).run(id, entity.id, cleanTitle || placeholder, cleanTitle ? 'user' : 'default', now, now, now);
    return getConversation(id);
  }

  function syncDefaultConversation(id) {
    db.prepare(`
      UPDATE bots SET (pinned, unread, last_time, last_preview) =
        (SELECT pinned, unread, last_time, last_preview FROM conversations WHERE id = ?)
      WHERE id = ? AND EXISTS (SELECT 1 FROM conversations WHERE id = ? AND is_default = 1)
    `).run(id, id, id);
  }

  function updateConversation(id, { title, titleSource, pinned } = {}) {
    if (title === undefined && titleSource === undefined && pinned === undefined) return getConversation(id);
    return transaction(() => {
      db.prepare(`
        UPDATE conversations SET title = COALESCE(?, title), title_source = COALESCE(?, title_source),
          pinned = COALESCE(?, pinned), updated_at = ? WHERE id = ?
      `).run(title ?? null, titleSource ?? null, pinned === undefined ? null : toIntBool(pinned),
        new Date().toISOString(), id);
      if (pinned !== undefined) syncDefaultConversation(id);
      return getConversation(id);
    });
  }

  function bumpConversationRevision(id) {
    return db.prepare(`
      UPDATE conversations SET revision = revision + 1, updated_at = ? WHERE id = ? RETURNING revision
    `).get(new Date().toISOString(), id)?.revision ?? null;
  }

  function getConversationAcpSession(conversationId, botId) {
    return db.prepare(`
      SELECT agy_conversation_id FROM conversation_acp_sessions WHERE conversation_id = ? AND bot_id = ?
    `).get(conversationId, botId)?.agy_conversation_id ?? null;
  }

  function setConversationAcpSession(conversationId, botId, agySessionId, expectedRevision = null) {
    return transaction(() => {
      const result = db.prepare(`
        INSERT INTO conversation_acp_sessions (conversation_id, bot_id, agy_conversation_id, updated_at)
        SELECT c.id, b.id, ?, ? FROM conversations c, bots b
        WHERE c.id = ? AND b.id = ? AND (? IS NULL OR c.revision = ?)
        ON CONFLICT(conversation_id, bot_id) DO UPDATE SET
          agy_conversation_id = excluded.agy_conversation_id, updated_at = excluded.updated_at
      `).run(agySessionId, new Date().toISOString(), conversationId, botId, expectedRevision, expectedRevision);
      if (result.changes && conversationId === botId) {
        db.prepare('UPDATE bots SET agy_conversation_id = ? WHERE id = ?').run(agySessionId, botId);
      }
      return Boolean(result.changes);
    });
  }

  function clearConversationAcpSessions(conversationId, botId = null) {
    transaction(() => {
      db.prepare(`
        DELETE FROM conversation_acp_sessions WHERE conversation_id = ? AND (? IS NULL OR bot_id = ?)
      `).run(conversationId, botId, botId);
      if (botId === null || botId === conversationId) {
        db.prepare('UPDATE bots SET agy_conversation_id = NULL WHERE id = ?').run(conversationId);
      }
    });
  }

  function clearBotAcpSessions(botId) {
    return transaction(() => {
      const result = db.prepare('DELETE FROM conversation_acp_sessions WHERE bot_id = ?').run(botId);
      db.prepare('UPDATE bots SET agy_conversation_id = NULL WHERE id = ?').run(botId);
      return Boolean(result.changes);
    });
  }

  function deleteConversation(id) {
    return transaction(() => {
      const existing = getConversation(id);
      if (!existing) return null;
      const revision = bumpConversationRevision(id);
      clearConversationAcpSessions(id);
      stmtDeleteThreadMessages.run(id);
      db.prepare('DELETE FROM dispatch_runs WHERE thread_id = ?').run(id);
      db.prepare('DELETE FROM conversations WHERE id = ?').run(id);
      let replacementConversation = null;
      if (!getConversation(existing.entityId)) {
        // Keep the canonical entity-ID thread address usable by V1 clients.
        replacementConversation = ensureDefaultConversation(getEntity(existing.entityId), revision);
        syncDefaultConversation(replacementConversation.id);
      }
      return { deletedId: id, replacementConversation };
    });
  }

  function getClientMessageDedup(key, now = Date.now()) {
    const row = db.prepare(`
      SELECT status_code, response_json FROM client_message_dedup WHERE dedup_key = ? AND created_at > ?
    `).get(key, now - CLIENT_MESSAGE_TTL_MS);
    return row ? { status: row.status_code, result: JSON.parse(row.response_json) } : null;
  }

  function acceptClientMessage(key, accept) {
    return transaction(() => {
      const now = Date.now();
      db.prepare('DELETE FROM client_message_dedup WHERE created_at <= ?').run(now - CLIENT_MESSAGE_TTL_MS);
      const cached = getClientMessageDedup(key, now);
      if (cached) return cached;
      const entry = accept();
      db.prepare(`
        INSERT INTO client_message_dedup (dedup_key, status_code, response_json, created_at) VALUES (?, ?, ?, ?)
      `).run(key, entry.status, JSON.stringify(entry.result), now);
      return entry;
    });
  }

  function sanitizeGroupMembers(memberIds = []) {
    const validIds = new Set(
      listEntities()
        .filter((e) => e.kind !== 'group')
        .map((e) => e.id)
    );
    const seen = new Set();
    const out = [];
    for (const rawId of Array.isArray(memberIds) ? memberIds : []) {
      const id = String(rawId || '').trim();
      if (id && validIds.has(id) && !seen.has(id)) {
        seen.add(id);
        out.push(id);
      }
    }
    return out;
  }

  function createBot(input = {}) {
    const kind = input.kind === 'group' ? 'group' : input.kind === 'chief' ? 'chief' : 'bot';
    const cleanName = String(input.name || '').trim();
    if (!cleanName) {
      throw new Error(kind === 'group' ? 'Group name is required' : 'Bot name is required');
    }

    const existingCount = Number(stmtCountBots.get()?.cnt || 0);
    const palette = CUSTOM_BOT_PALETTES[existingCount % CUSTOM_BOT_PALETTES.length];
    const idPrefix = kind === 'group' ? 'grp' : 'custom';
    const id =
      String(input.id || '').trim() ||
      `${idPrefix}_${Date.now().toString(36)}_${crypto.randomBytes(2).toString('hex')}`;
    const short = makeShortLabel(cleanName, input.short);
    const cleanEngine = normalizeEngineKind(input.engine);
    const cleanModel =
      input.model !== undefined
        ? String(input.model).trim()
        : cleanEngine === 'local'
          ? ''
          : 'gemini-4-hydrogen-high';
    const members = kind === 'group' ? sanitizeGroupMembers(input.members) : [];
    const role =
      kind === 'group'
        ? isAutoOrEmptyGroupSubtitle(input.role)
          ? `${members.length} members`
          : String(input.role).trim()
        : String(input.role || 'Domain Specialist').trim();
    const subtitle =
      kind === 'group'
        ? isAutoOrEmptyGroupSubtitle(input.subtitle)
          ? `${members.length} members`
          : String(input.subtitle).trim()
        : String(input.subtitle || `Online · ${role}`).trim();
    const createdAt = input.createdAt || new Date().toISOString();
    const time = input.lastTime || nowHHMM();

    return transaction(() => {
      stmtInsertBot.run(
        id,
        kind,
        cleanName,
        short,
        role,
        subtitle,
        input.color || palette[0],
        input.bg1 || palette[1],
        input.bg2 || palette[2],
        String(input.avatarUrl || '').trim(),
        toIntBool(input.pinned, 0),
        Number(input.unread ?? 0),
        time,
        input.lastPreview || (kind === 'group' ? `${cleanName} created` : `${cleanName} ready`),
        cleanEngine,
        cleanModel,
        String(input.tone || '').trim(),
        toIntBool(input.sandbox, 1),
        JSON.stringify(Array.isArray(input.skills) ? input.skills : []),
        String(input.keywords ?? cleanName).trim(),
        JSON.stringify(members),
        input.agyConversationId || null,
        toIntBool(input.custom, 1),
        existingCount + 10,
        createdAt
      );
      const entity = getEntity(id);
      ensureDefaultConversation(entity);

      if (kind === 'bot') {
        const board = getEntity('grp_board');
        if (board && !board.members.includes(id)) {
          const nextMembers = [...board.members, id];
          updateBot('grp_board', {
            members: nextMembers,
            role: `${nextMembers.length} members`,
            subtitle: `${nextMembers.length} members`,
          });
        }
      }

      return entity;
    });
  }

  function createGroup(input = {}) {
    return createBot({
      ...input,
      kind: 'group',
      custom: 1,
    });
  }

  function updateBot(id, patch = {}) {
    const existing = getEntity(id);
    if (!existing) return null;

    const sets = [];
    const values = [];

    const mapSimple = [
      ['kind', 'kind'],
      ['name', 'name'],
      ['short', 'short'],
      ['role', 'role'],
      ['subtitle', 'subtitle'],
      ['color', 'color'],
      ['bg1', 'bg1'],
      ['bg2', 'bg2'],
      ['avatarUrl', 'avatar_url'],
      ['lastTime', 'last_time'],
      ['lastPreview', 'last_preview'],
      ['model', 'model'],
      ['tone', 'tone'],
      ['keywords', 'keywords'],
    ];

    for (const [jsKey, colName] of mapSimple) {
      if (Object.prototype.hasOwnProperty.call(patch, jsKey) && patch[jsKey] !== undefined) {
        sets.push(`${colName} = ?`);
        values.push(String(patch[jsKey]));
      }
    }

    if (Object.prototype.hasOwnProperty.call(patch, 'engine') && patch.engine !== undefined) {
      sets.push('engine = ?');
      const nextEngine =
        id === 'chief' || existing.kind === 'chief' ? 'acp' : normalizeEngineKind(patch.engine);
      values.push(nextEngine);
    }

    if (Object.prototype.hasOwnProperty.call(patch, 'pinned') && patch.pinned !== undefined) {
      sets.push('pinned = ?');
      values.push(toIntBool(patch.pinned, 0));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'sandbox') && patch.sandbox !== undefined) {
      sets.push('sandbox = ?');
      values.push(toIntBool(patch.sandbox, 1));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'custom') && patch.custom !== undefined) {
      sets.push('custom = ?');
      values.push(toIntBool(patch.custom, 0));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'unread') && patch.unread !== undefined) {
      sets.push('unread = ?');
      values.push(Math.max(0, Number(patch.unread) || 0));
    } else if (typeof patch.unreadDelta === 'number' && patch.unreadDelta !== 0) {
      sets.push('unread = MAX(0, unread + ?)');
      values.push(patch.unreadDelta);
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'skills') && patch.skills !== undefined) {
      sets.push('skills_json = ?');
      values.push(JSON.stringify(Array.isArray(patch.skills) ? patch.skills : []));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'members') && patch.members !== undefined) {
      const cleanMembers = existing.kind === 'group' ? sanitizeGroupMembers(patch.members) : [];
      sets.push('members_json = ?');
      values.push(JSON.stringify(cleanMembers));
      if (existing.kind === 'group') {
        const countLabel = `${cleanMembers.length} members`;
        if (!Object.prototype.hasOwnProperty.call(patch, 'role') || patch.role === undefined) {
          sets.push('role = ?');
          values.push(countLabel);
        }
        if (
          (!Object.prototype.hasOwnProperty.call(patch, 'subtitle') || patch.subtitle === undefined) &&
          isAutoOrEmptyGroupSubtitle(existing.subtitle)
        ) {
          sets.push('subtitle = ?');
          values.push(countLabel);
        }
      }
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'agyConversationId')) {
      sets.push('agy_conversation_id = ?');
      values.push(patch.agyConversationId ? String(patch.agyConversationId) : null);
    }

    if (sets.length === 0) return existing;

    return transaction(() => {
      values.push(String(id));
      db.prepare(`UPDATE bots SET ${sets.join(', ')} WHERE id = ?`).run(...values);
      const entity = getEntity(id);
      if (['name', 'pinned', 'unread', 'unreadDelta', 'lastTime', 'lastPreview'].some((key) => patch[key] !== undefined)) {
        db.prepare(`
          UPDATE conversations SET title = CASE
            WHEN title_source = 'default' AND title = ? THEN ? ELSE title END,
            pinned = ?, unread = ?, last_time = ?, last_preview = ?, updated_at = ?
          WHERE id = ? AND is_default = 1
        `).run(existing.name, entity.name, toIntBool(entity.pinned), entity.unread,
          entity.lastTime, entity.lastPreview, new Date().toISOString(), id);
      }
      if (Object.prototype.hasOwnProperty.call(patch, 'agyConversationId')) {
        if (entity.agyConversationId) setConversationAcpSession(id, id, entity.agyConversationId);
        else clearConversationAcpSessions(id, id);
      }
      return entity;
    });
  }

  function deleteBot(id) {
    const existing = getEntity(id);
    if (!existing || existing.id === 'chief' || existing.kind === 'chief') return false;

    return transaction(() => {
      for (const conversationId of getEntityConversationIds(existing.id)) {
        bumpConversationRevision(conversationId);
        stmtDeleteThreadMessages.run(conversationId);
        db.prepare('DELETE FROM dispatch_runs WHERE thread_id = ?').run(conversationId);
      }
      clearBotAcpSessions(existing.id);
      const res = stmtDeleteBot.run(existing.id);

      if (existing.kind !== 'group') {
        const groups = db.prepare("SELECT * FROM bots WHERE kind = 'group'").all();
        for (const grpRow of groups) {
          const members = safeParseJson(grpRow.members_json, []);
          if (members.includes(existing.id)) {
            const nextMembers = members.filter((m) => m !== existing.id);
            const countLabel = `${nextMembers.length} members`;
            const nextSubtitle = isAutoOrEmptyGroupSubtitle(grpRow.subtitle)
              ? countLabel
              : grpRow.subtitle;
            db.prepare('UPDATE bots SET members_json = ?, role = ?, subtitle = ? WHERE id = ?').run(
              JSON.stringify(nextMembers),
              countLabel,
              nextSubtitle,
              grpRow.id
            );
          }
        }
      }

      return Number(res?.changes || 0) > 0;
    });
  }

  function getMessages(threadId, opts = {}) {
    const limit = Math.max(1, Math.min(1000, Number(opts?.limit || 200)));
    return stmtMessagePage.all(String(threadId), limit).reverse().map(rowToMessage);
  }

  function getMessagePage(threadId, { limit, before }) {
    const id = String(threadId);
    const rows = before
      ? stmtEarlierMessages.all(id, before, id, limit + 1)
      : stmtMessagePage.all(id, limit + 1);
    const hasMore = rows.length > limit;
    if (hasMore) rows.pop();
    return {
      threadId: id,
      messages: rows.reverse().map(rowToMessage),
      nextCursor: hasMore ? rows[0].id : null,
      hasMore,
    };
  }

  function getTurnHistory(threadId, userMessageId, limit, includeUser = false) {
    return stmtTurnHistory.all(threadId, Number(includeUser), userMessageId, limit).reverse().map(rowToMessage);
  }

  function saveRun(run, status) {
    stmtSaveRun.run(run.runId, run.threadId, run.threadName, run.botId, run.botName,
      status, run.startedAt, Date.now());
  }

  function interruptStaleRuns() {
    db.prepare("UPDATE runs SET status = 'interrupted', updated_at = ? WHERE status IN ('running', 'waiting_permission')")
      .run(Date.now());
    db.prepare("UPDATE dispatch_runs SET status = 'interrupted', updated_at = ? WHERE status IN ('running', 'waiting_permission')")
      .run(new Date().toISOString());
  }

  function getRecentRuns(limit) {
    return stmtRecentRuns.all(limit).map((row) => ({ ...row }));
  }

  function addMessage(threadIdOrMsg, maybeMsg) {
    const input =
      typeof threadIdOrMsg === 'string'
        ? { ...(maybeMsg || {}), threadId: threadIdOrMsg }
        : { ...(threadIdOrMsg || {}) };

    if (!input.threadId) {
      throw new Error('addMessage requires threadId');
    }

    const id =
      input.id ||
      `msg_${Date.now().toString(36)}_${crypto.randomBytes(4).toString('hex')}`;
    const role = input.role || 'bot';
    const senderId = input.senderId ?? null;
    const type = input.type || 'text';
    const text = input.text == null ? '' : String(input.text);
    const metaJson =
      input.meta === undefined || input.meta === null
        ? null
        : typeof input.meta === 'string'
          ? input.meta
          : JSON.stringify(input.meta);
    const time = input.time || nowHHMM();
    const createdAt = input.createdAt || new Date().toISOString();

    return transaction(() => {
      const threadId = String(input.threadId);
      const conversation = getConversation(threadId);
      if (!conversation || (input.expectedRevision !== undefined && conversation.revision !== input.expectedRevision)) {
        return null;
      }
      const entity = getEntity(conversation.entityId);
      stmtInsertMessage.run(id, threadId, role, senderId, type, text, metaJson, time, createdAt);

      let preview = null;
      if (input.updatePreview !== false && type !== 'routing_trace') {
        if (input.previewOverride != null) {
          preview = input.previewOverride;
        } else if (text.trim()) {
          const sender = entity?.kind === 'group' && getEntity(senderId);
          preview = formatPreview(sender ? `${sender.name}: ${text}` : text);
        }
      }
      db.prepare(`
        UPDATE conversations SET last_time = COALESCE(?, last_time), last_preview = COALESCE(?, last_preview),
          unread = unread + ?, last_activity_at = MAX(last_activity_at, ?), updated_at = ?
        WHERE id = ?
      `).run(preview === null ? null : time, preview, toIntBool(input.incrementUnread),
        createdAt, new Date().toISOString(), threadId);
      if (role === 'user' && type === 'text' && text.trim() && conversation.titleSource === 'default' &&
          (!conversation.isDefault || /^(?:新对话|new chat)$/i.test(conversation.title))) {
        const firstLine = text.trim().split(/\r\n?|\n/, 1)[0].trim().replace(/\s+/g, ' ');
        const title = Array.from(firstLine).slice(0, 36).join('').trimEnd();
        updateConversation(threadId, { title, titleSource: 'auto' });
      }
      if (conversation.isDefault) syncDefaultConversation(threadId);
      return rowToMessage(stmtGetMessage.get(id));
    });
  }

  function updateMessage(id, patch = {}) {
    const existing = stmtGetMessage.get(String(id));
    if (!existing) return null;

    const sets = [];
    const values = [];

    if (Object.prototype.hasOwnProperty.call(patch, 'text') && patch.text !== undefined) {
      sets.push('text = ?');
      values.push(String(patch.text));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'type') && patch.type !== undefined) {
      sets.push('type = ?');
      values.push(String(patch.type));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'role') && patch.role !== undefined) {
      sets.push('role = ?');
      values.push(String(patch.role));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'senderId')) {
      sets.push('sender_id = ?');
      values.push(patch.senderId ? String(patch.senderId) : null);
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'time') && patch.time !== undefined) {
      sets.push('time = ?');
      values.push(String(patch.time));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'meta')) {
      sets.push('meta_json = ?');
      values.push(
        patch.meta === null || patch.meta === undefined
          ? null
          : typeof patch.meta === 'string'
            ? patch.meta
            : JSON.stringify(patch.meta)
      );
    }

    if (sets.length > 0) {
      values.push(String(id));
      db.prepare(`UPDATE messages SET ${sets.join(', ')} WHERE id = ?`).run(...values);
    }

    const updated = rowToMessage(stmtGetMessage.get(String(id)));
    if (
      updated &&
      patch.updatePreview !== false &&
      Object.prototype.hasOwnProperty.call(patch, 'text') &&
      updated.type !== 'routing_trace' &&
      updated.text.trim()
    ) {
      const latestRow = db
        .prepare(
          "SELECT id FROM messages WHERE thread_id = ? AND type != 'routing_trace' ORDER BY rowid DESC LIMIT 1"
        )
        .get(updated.threadId);
      if (latestRow && latestRow.id === updated.id) {
        transaction(() => {
          db.prepare('UPDATE conversations SET last_time = ?, last_preview = ?, updated_at = ? WHERE id = ?')
            .run(updated.time || nowHHMM(), formatPreview(updated.text), new Date().toISOString(), updated.threadId);
          syncDefaultConversation(updated.threadId);
        });
      }
    }

    return updated;
  }

  function markRead(threadId) {
    markConversationRead(threadId);
    return getEntity(threadId);
  }

  function markConversationRead(id) {
    return transaction(() => {
      db.prepare('UPDATE conversations SET unread = 0, updated_at = ? WHERE id = ? AND unread != 0')
        .run(new Date().toISOString(), id);
      syncDefaultConversation(id);
      return getConversation(id);
    });
  }

  function resetBotConversation(id) {
    resetConversation(id);
    return getEntity(id);
  }

  function resetConversation(id) {
    return transaction(() => {
      bumpConversationRevision(id);
      clearConversationAcpSessions(id);
      return getConversation(id);
    });
  }

  function clearThreadMessages(threadId) {
    clearConversation(threadId);
    return getEntity(threadId);
  }

  function clearConversation(id) {
    return transaction(() => {
      resetConversation(id);
      stmtDeleteThreadMessages.run(id);
      db.prepare(`
        UPDATE conversations SET unread = 0, last_preview = '', last_time = '', last_activity_at = ?, updated_at = ?
        WHERE id = ?
      `).run(new Date().toISOString(), new Date().toISOString(), id);
      syncDefaultConversation(id);
      return getConversation(id);
    });
  }

  function createDispatchRun(run = {}) {
    const id =
      run.id ||
      `run_${Date.now().toString(36)}_${crypto.randomBytes(3).toString('hex')}`;
    const nowIso = new Date().toISOString();
    stmtInsertDispatchRun.run(
      id,
      String(run.threadId || 'chief'),
      run.botId ? String(run.botId) : null,
      String(run.status || 'running'),
      String(run.summary || ''),
      JSON.stringify(Array.isArray(run.tasks) ? run.tasks : []),
      run.error ? String(run.error) : null,
      run.createdAt || nowIso,
      run.updatedAt || nowIso
    );
    return rowToDispatchRun(stmtGetDispatchRun.get(id));
  }

  function updateDispatchRun(id, patch = {}) {
    const existing = stmtGetDispatchRun.get(String(id));
    if (!existing) return null;

    const sets = [];
    const values = [];

    if (Object.prototype.hasOwnProperty.call(patch, 'status') && patch.status !== undefined) {
      sets.push('status = ?');
      values.push(String(patch.status));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'summary') && patch.summary !== undefined) {
      sets.push('summary = ?');
      values.push(String(patch.summary));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'botId')) {
      sets.push('bot_id = ?');
      values.push(patch.botId ? String(patch.botId) : null);
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'tasks') && patch.tasks !== undefined) {
      sets.push('tasks_json = ?');
      values.push(JSON.stringify(Array.isArray(patch.tasks) ? patch.tasks : []));
    }
    if (Object.prototype.hasOwnProperty.call(patch, 'error')) {
      sets.push('error = ?');
      values.push(patch.error ? String(patch.error) : null);
    }

    sets.push('updated_at = ?');
    values.push(new Date().toISOString());
    values.push(String(id));

    db.prepare(`UPDATE dispatch_runs SET ${sets.join(', ')} WHERE id = ?`).run(...values);
    return rowToDispatchRun(stmtGetDispatchRun.get(String(id)));
  }

  function listDispatchRuns(opts = {}) {
    const clauses = [];
    const values = [];
    if (opts?.threadId) {
      clauses.push('thread_id = ?');
      values.push(String(opts.threadId));
    }
    if (opts?.status) {
      clauses.push('status = ?');
      values.push(String(opts.status));
    }
    const limit = Math.max(1, Math.min(500, Number(opts?.limit || 50)));
    const whereSql = clauses.length ? `WHERE ${clauses.join(' AND ')}` : '';
    values.push(limit);

    const rows = db
      .prepare(`SELECT * FROM dispatch_runs ${whereSql} ORDER BY created_at DESC LIMIT ?`)
      .all(...values);
    return rows.map(rowToDispatchRun);
  }

  function close() {
    try {
      db.close();
    } catch {
      // Already closed
    }
  }

  return {
    close,
    transaction,
    afterCommit,
    getSetting,
    setSetting,
    listEntities,
    getEntity,
    createBot,
    createGroup,
    updateBot,
    deleteBot,
    ensureDefaultConversation,
    listConversations,
    getEntityConversationIds,
    getConversation,
    createConversation,
    updateConversation,
    bumpConversationRevision,
    deleteConversation,
    getConversationAcpSession,
    setConversationAcpSession,
    clearConversationAcpSessions,
    clearBotAcpSessions,
    getClientMessageDedup,
    acceptClientMessage,
    getMessages,
    getMessagePage,
    getTurnHistory,
    saveRun,
    interruptStaleRuns,
    getRecentRuns,
    addMessage,
    updateMessage,
    markRead,
    markConversationRead,
    resetBotConversation,
    resetConversation,
    clearThreadMessages,
    clearConversation,
    createDispatchRun,
    updateDispatchRun,
    listDispatchRuns,
  };
}
