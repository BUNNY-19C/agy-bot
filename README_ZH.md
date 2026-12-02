# Agy Bot

[English](./README.md) | **简体中文**

专为 **Antigravity** 打造的 Telegram 风格多智能体 IM 工作台插件。云端直接走官方 **ACP 协议（`agy acp --stdio`）**，本地可按角色混搭任意 **OpenAI 兼容本地模型**（`oMLX`、`LM Studio`、`Ollama` 或自定义端点）。

纯原生 Node.js ESM（内置 `node:sqlite` WAL 持久化），**零第三方 npm 依赖**，通过 Antigravity 原生 Aux Pane Sidecar（`sidecars/client/sidecar.json`）挂载运行。

![Agy Bot 中文界面](./docs/images/ui-zh.png)

> *上图为组装完专员与群聊后的演示工作台；默认初次安装仅包含 **首席执行官（CEO）** 一个角色，专员和群聊均按需新建。*

## 核心特性

- **顶级官方模型 + 额度自由**：直接复用本机已登录的 Antigravity 订阅模型（`Gemini 4 Neon` / `Carbon` / `Hydrogen`、`Claude Opus / Sonnet` 等），无需额外 API Key。
- **严格遵守官方 ToS**：仅调用未修改的官方 `agy acp --stdio` 与 Sidecar 接口，仅监听 `127.0.0.1` 回环地址，不提取 OAuth Token，不对外充当模型中转代理。
- **隐私对话纯本地跑**：任意角色均可一键切换至本机 OpenAI 兼容服务端点（`oMLX`、`LM Studio`、`Ollama`），闲聊与敏感信息数据不出本机。
- **极简开箱，按需建团队**：初次安装默认只有 **首席执行官（CEO）** 一个角色。可直接在对话里让首席创建专员，或点击左上角 `+` 手动配置专员与思考深度；多个专员可由首席并行派单、自动汇总。
- **自由创建多 Bot 群聊**：点击 `+` 切换到「新建群组」，自由勾选成员拉群开会，支持 `@专员名称` 精准接力发言。
- **交互式权限审批 & 图片大图预览**：直接在对话流内确认或拒绝 ACP 工具调用权限；Bot 生成的本地图片支持侧边栏点击缩略图并全屏 Lightbox 放大查看。
- **中英双语即时切换**：顶部栏支持 `EN / 中文` 一键切换，词条结构模块化存放在 [`sidecars/client/web/i18n.js`](./sidecars/client/web/i18n.js)，欢迎社区补充日语、葡语等更多语言。

## 架构总览

![Agy Bot 架构总览](./docs/images/architecture.png)

## 环境要求

- 已安装并登录 **Antigravity 桌面端** 与 **`agy` CLI**（确保 `agy` 位于 `PATH` 或 `~/.local/bin/agy`）
- **Node.js >= 22.13.0**（使用内置 `node:sqlite`，无需执行 `npm install`）

## 安装方法

### 方式一：直接克隆到 Antigravity 插件目录（推荐）

```bash
mkdir -p ~/.gemini/config/plugins
git clone https://github.com/JerryXiong/agy-bot ~/.gemini/config/plugins/agy-bot
```

执行官方严格校验确认无误：

```bash
agy plugin validate ~/.gemini/config/plugins/agy-bot --strict
```

之后在 Antigravity 插件设置中启用 **Agy Bot**（或在对话中让 Agent 打开 Agy Bot）即可停靠右侧边栏使用，同时在 `http://127.0.0.1:8790` 提供完整双栏大窗体验。

### 方式二：通过 `agy plugin install` 安装本地目录

```bash
agy plugin install ~/.gemini/config/plugins/agy-bot
```

## 本机 OpenAI 兼容模型配置

![本机 OpenAI 兼容端点配置](./docs/images/ui-local-llm.png)

1. 新建或选中任意专员 Bot，点击右上角 **档案/路由** 打开侧边抽屉（首席执行官默认锁定使用官方 ACP）。
2. 在 **本机 OpenAI 兼容端点配置** 区域点击快捷预设（**oMLX :8000**、**LM Studio :1234**、**Ollama :11434** 或 **Custom OpenAI API**），按需修改端口或填写可选 API Key。
3. 点击 **保存并测试连通** 自动探测已加载的本地对话模型。
4. 随后可为任意专员单独切换引擎（官方 ACP 云端 vs 本机 OpenAI 兼容端点）。

也支持环境变量覆盖：`LOCAL_LLM_URL`、`LOCAL_LLM_API_KEY`、`AGY_BOT_ACP_BIN`、`AGY_BOT_STANDALONE_PORT`。

## 进阶：通过 Tailscale 从 iPhone 私有访问（TODO / 可选）

实测 Antigravity 自带 Remote Control 暂不支持加载第三方 Aux Pane 插件。若需在外出时从手机安全访问本机独立大窗（无需暴露 `0.0.0.0`），可通过 Tailscale 私有内网直连：

```bash
tailscale serve --bg 8790
```

## 参与多语言贡献（`i18n.js`）

目前内置 **English** 与 **简体中文**，词条字典位于 [`sidecars/client/web/i18n.js`](./sidecars/client/web/i18n.js)。欢迎复制 `en` 对象提交 PR 扩充日语、葡萄牙语等更多语言包。

## 测试与打包发布

运行测试与官方严格校验：

```bash
node --test sidecars/client/test/*.test.mjs
agy plugin validate . --strict
```

打包 Release `.zip` 并自动写入 `marketplace.json` 的 SHA-256 校验值：

```bash
node scripts/package-release.mjs --repo JerryXiong/agy-bot
```

## 开源协议

[MIT](./LICENSE) — 作者：[Jerry Xiong (@Jerry_Galaxy)](https://x.com/Jerry_Galaxy)
