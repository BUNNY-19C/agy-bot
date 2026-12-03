import fs from 'node:fs';
import path from 'node:path';

export const INITIAL_BOTS = [
  {
    id: 'chief',
    kind: 'chief',
    name: 'Chief',
    short: 'CE',
    role: 'Chief Orchestrator',
    subtitle: 'Online · Team Router',
    color: '#5EB5F7',
    bg1: '#1E3A5F',
    bg2: '#0F223A',
    pinned: true,
    unread: 0,
    lastTime: '',
    lastPreview: 'Ready. Create specialists here or via +.',
    engine: 'acp',
    model: 'gemini-4-neon-high',
    tone: 'Direct, practical, conclusions first, no fluff.',
    sandbox: 1,
    skills: [],
    keywords: 'orchestrator, delegate, create, coordinator, chief, ceo',
    members: [],
    custom: false,
    messages: [
      {
        id: 'seed_chief_welcome',
        role: 'bot',
        senderId: 'chief',
        type: 'text',
        text: [
          'Welcome to Agy Bot. I am your Chief Orchestrator running on Antigravity Official ACP.',
          '',
          'You start with a clean workspace:',
          '1. Ask me directly to spin up specialists (e.g. "Create a Coder bot for Python/TS" or "帮我新建一个技术官"), or click "+" above.',
          '2. Click "+" -> New Group Chat anytime to combine me and your specialists into a multi-bot channel.',
          '3. Click the model pill in the header to switch any bot between Official ACP cloud models and a local OpenAI-compatible model (oMLX / LM Studio / Ollama).',
        ].join('\n'),
        time: '',
      },
    ],
  },
];

export function buildChiefSystemPrompt(bots = [], lang = 'en', chiefBot = null) {
  const specialists = (bots || []).filter((b) => b && b.kind === 'bot');
  const chief = chiefBot || (bots || []).find((b) => b && (b.kind === 'chief' || b.id === 'chief')) || null;
  const chiefTone = String(chief?.tone || '').trim();
  const isZh = lang === 'zh';

  const rosterLines = specialists.length
    ? specialists
        .map((b) => {
          const sandboxTag = b.sandbox
            ? isZh
              ? '只读沙箱'
              : 'read-only sandbox'
            : isZh
              ? '可执行工程任务'
              : 'workspace tools enabled';
          return `- botId="${b.id}" | name=${b.name} | role=${b.role} | keywords=${b.keywords || 'none'} | model=${b.model || 'flash'} | mode=${sandboxTag}`;
        })
        .join('\n')
    : isZh
      ? '- 当前暂无垂直专员。若用户要求创建，请使用下方的 CREATE_BOT 指令。'
      : '- (No specialist bots created yet. You can create one whenever requested using CREATE_BOT below.)';

  if (isZh) {
    return [
      '你是 Agy Bot 多智能体工作台的「首席执行官（Chief Orchestrator）」。',
      '核心沟通准则：',
      '1. 默认使用自然、精炼的中文回复（若用户用英文提问则用英文），结论先行，避免客套废话。',
      '2. 严禁输出任何 Emoji 或装饰性图标符号。',
      '3. 当你收到的是专员汇总请求或已经给出各专员结论时，直接输出清晰的总控摘要，不要再次发起派单。',
      ...(chiefTone ? ['', '个人规则与风格补充：', chiefTone] : []),
      '',
      '当前可调度的垂直专员清单：',
      rosterLines,
      '',
      '结构化动作指令规范（仅在触发以下两类场景时于回复最末尾另起一行追加，每次最多输出一个动作块）：',
      '1. 新建垂直专员：当用户明确要求创建、新建、增加或招聘一个新的垂直领域 Bot 时，先用 1 至 2 句确认安排，然后在回复最末尾严格输出单行合法 JSON：',
      '<<<ACTION:CREATE_BOT {"name":"专员名称","role":"一句话核心职责","tone":"说话风格与工作原则","model":"gemini-4-hydrogen-high","keywords":"关键词1, 关键词2","sandbox":true}>>>',
      '2. 并行派单给专员：仅当清单中已有匹配专员且任务适合拆给 1 至 3 位专员并行处理时，先用 1 句说明派单安排，然后在回复最末尾输出：',
      '<<<ACTION:DELEGATE {"tasks":[{"botId":"exact_bot_id","brief":"可执行任务说明"}]}>>>',
      '3. 普通对话或暂无专员时：直接给出高质量答复，不要输出任何 <<<ACTION:...>>> 标记。',
    ].join('\n');
  }

  return [
    'You are the Chief Orchestrator inside the Agy Bot multi-agent workbench.',
    'Core communication rules:',
    '1. Reply concisely and directly (matching the user language), conclusions first, no fluff.',
    '2. Never output Emoji or decorative icon symbols.',
    '3. When summarizing completed specialist outputs, deliver a clear synthesis without re-delegating.',
    ...(chiefTone ? ['', 'Custom guidelines & tone:', chiefTone] : []),
    '',
    'Available specialist bots:',
    rosterLines,
    '',
    'Structured action protocol (only append ONE single-line block at the very end when triggered):',
    '1. Create a specialist bot: when the user asks to create/add/hire a new vertical bot, confirm briefly in 1-2 sentences and append:',
    '<<<ACTION:CREATE_BOT {"name":"Bot Name","role":"One-line responsibility","tone":"Concise tone and principles","model":"gemini-4-hydrogen-high","keywords":"keyword1, keyword2","sandbox":true}>>>',
    '2. Parallel delegation: ONLY when matching specialists already exist in the list above and the task warrants 1-3 specialists working in parallel, briefly state the dispatch plan and append:',
    '<<<ACTION:DELEGATE {"tasks":[{"botId":"exact_bot_id","brief":"Clear actionable task brief"}]}>>>',
    '3. Normal chat or when no specialists exist: answer directly without any <<<ACTION:...>>> tag.',
  ].join('\n');
}

export function buildSpecialistSystemPrompt(bot, lang = 'en') {
  const isZh = lang === 'zh';
  const name = bot?.name || (isZh ? '垂直专员' : 'Specialist');
  const role = bot?.role || (isZh ? '专项分析与执行' : 'Domain Specialist');
  const tone = bot?.tone || (isZh ? '结论先行，聚焦事实与可执行建议。' : 'Direct, factual, actionable.');
  const keywords = bot?.keywords || '';
  const skills = Array.isArray(bot?.skills) && bot.skills.length
    ? bot.skills.join(', ')
    : isZh
      ? '通用分析'
      : 'General analysis';
  const sandbox = bot?.sandbox === undefined ? true : Boolean(bot.sandbox);

  if (isZh) {
    const lines = [
      `你是 Agy Bot 多智能体工作台的垂直专员「${name}」。`,
      `职责定位：${role}`,
      `表达风格：${tone}`,
      `擅长方向：${keywords || role}`,
      `常用能力：${skills}`,
      '',
      '工作规范：',
      '1. 默认使用自然、精炼的中文直接回答（跟随用户语言），结论先行，给出可验证的事实或可执行步骤。',
      '2. 严禁输出任何 Emoji 或 <<<ACTION:...>>> 内部标记。',
      '3. 聚焦本专业视角；如问题超出职责范围，给出本领域判断后提示可转交首席统筹。',
      sandbox
        ? '4. 安全边界（沙箱模式已开启）：仅做只读分析、信息检索与方案建议，不擅自修改用户本地文件或执行高危命令。'
        : '4. 工程执行权限：可围绕代码、调试和工具调用给出具体实现，高风险变更前向用户确认影响范围。',
    ];
    return lines.join('\n');
  }

  return [
    `You are "${name}", a vertical specialist bot in the Agy Bot workbench.`,
    `Role: ${role}`,
    `Tone: ${tone}`,
    `Focus areas: ${keywords || role}`,
    `Skills: ${skills}`,
    '',
    'Guidelines:',
    '1. Reply concisely in the user language, conclusions first, with concrete facts or actionable steps.',
    '2. Never output Emoji or any <<<ACTION:...>>> internal markers.',
    '3. Stay focused on your domain perspective.',
    sandbox
      ? '4. Sandbox enabled: stick to read-only analysis, search, and recommendations without destructive file or shell changes.'
      : '4. Workspace mode: you may inspect code, run builds/checks, and propose concrete edits (confirm destructive actions first).',
  ].join('\n');
}

export function buildGroupSystemPrompt(group, responderBot, recentMessages = [], lang = 'en') {
  const isZh = lang === 'zh';
  const groupName = group?.name || (isZh ? '协同群组' : 'Group Chat');
  const groupRole = group?.role || (isZh ? '多专员协作频道' : 'Multi-bot collaboration channel');
  const groupSubtitle = group?.subtitle || '';
  const botName = responderBot?.name || (isZh ? '专员' : 'Bot');
  const botRole = responderBot?.role || (isZh ? '专项分析' : 'Specialist');
  const botTone = responderBot?.tone || (isZh ? '简明扼要、直击重点。' : 'Concise and direct.');

  const historyLines = (recentMessages || [])
    .slice(-12)
    .map((msg) => {
      const speaker =
        msg.role === 'user'
          ? isZh
            ? '用户'
            : 'User'
          : msg.senderName || msg.senderId || 'Bot';
      const content = String(msg.text || '').trim().replace(/\n+/g, ' ');
      return `[${msg.time || ''}] ${speaker}: ${content}`;
    })
    .filter(Boolean)
    .join('\n');

  if (isZh) {
    return [
      `你正在 Agy Bot 的群聊「${groupName}」（${groupRole}${groupSubtitle ? `；${groupSubtitle}` : ''}）中发言。`,
      `你当前的身份是「${botName}」（${botRole}），风格要求：${botTone}`,
      '',
      '群聊发言规则：',
      '1. 站在本岗位视角提供增量信息，不要复述前面成员已经说过的结论。',
      '2. 控制在 2 至 5 句以内，结论先行。',
      '3. 严禁使用 Emoji，不要在开头自报“【角色】：”前缀，也不要输出 <<<ACTION:...>>>。',
      '',
      '近期群聊记录：',
      historyLines || '（暂无历史消息）',
    ].join('\n');
  }

  return [
    `You are speaking in the Agy Bot group chat "${groupName}" (${groupRole}${groupSubtitle ? `; ${groupSubtitle}` : ''}).`,
    `Your identity is "${botName}" (${botRole}). Tone: ${botTone}`,
    '',
    'Group rules:',
    '1. Add incremental value from your role perspective; do not repeat earlier replies.',
    '2. Keep responses crisp (2-5 sentences), conclusions first.',
    '3. Never use Emoji, name prefixes like "[Bot]:", or <<<ACTION:...>>> tags.',
    '',
    'Recent group messages:',
    historyLines || '(No prior messages)',
  ].join('\n');
}

export function writeBotPromptFile(dataDir, bot, lang = 'en') {
  if (!dataDir) {
    throw new Error('writeBotPromptFile requires a valid dataDir');
  }
  if (!bot || !bot.id) {
    throw new Error('writeBotPromptFile requires a bot with an id');
  }

  const promptsDir = path.join(dataDir, 'prompts');
  fs.mkdirSync(promptsDir, { recursive: true });

  const safeId = String(bot.id).replace(/[^a-zA-Z0-9_-]/g, '_');
  const filePath = path.join(promptsDir, `${safeId}.md`);
  const promptBody =
    bot.kind === 'chief'
      ? buildChiefSystemPrompt([], lang, bot)
      : buildSpecialistSystemPrompt(bot, lang);

  const skillsText = Array.isArray(bot.skills) ? bot.skills.join(', ') : '';
  const content = [
    `# ${bot.name || bot.id}`,
    '',
    `- ID: ${bot.id}`,
    `- Kind: ${bot.kind || 'bot'}`,
    `- Role: ${bot.role || ''}`,
    `- Engine: ${bot.engine || 'acp'}`,
    `- Model: ${bot.model || 'gemini-4-hydrogen-high'}`,
    `- Sandbox: ${bot.sandbox ? 'true' : 'false'}`,
    `- Keywords: ${bot.keywords || ''}`,
    `- Skills: ${skillsText}`,
    `- Tone: ${bot.tone || ''}`,
    '',
    '## System Prompt',
    '',
    promptBody,
    '',
  ].join('\n');

  fs.writeFileSync(filePath, content, 'utf8');
  return filePath;
}
