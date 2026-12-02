---
name: agy-bot-panel
description: Open and interact with the Agy Bot multi-agent IM sidecar panel in Antigravity's auxiliary pane or standalone browser window. Use when the user wants to open Agy Bot, chat with Chief, create specialist bots or group chats, or configure Official ACP cloud models and local OpenAI-compatible LLMs (oMLX, LM Studio, Ollama).
---

# Agy Bot Panel

Agy Bot is a local multi-agent IM client running as an Antigravity UI sidecar (`agy-bot/client`). Fresh installations start with a single Chief orchestrator (`chief`), and users can create any custom specialist bot or group chat on demand—either by chatting with Chief or via the `+` modal—backed by local SQLite WAL persistence (`agy-bot.db`), Official Antigravity ACP (`agy acp --stdio`), and any local OpenAI-compatible endpoint.

## Opening the Panel

- **Antigravity Auxiliary Pane**: Surface the clickable sidecar pill once the `agy-bot` plugin is enabled and running:

  ```markdown
  [Agy Bot](sidecar://agy-bot/client/)
  ```

- **Standalone Desktop Window**: When running with default settings, the sidecar also listens on `http://127.0.0.1:8790` (configurable via `AGY_BOT_STANDALONE_PORT`). Click the header button (`Open Window` / `独立大窗`) to launch the two-column workspace in a browser.

## Core Workflows

1. **Dynamic Specialist Bot Creation**: Ask Chief to create a new specialist (e.g., `"Create a Code Reviewer bot focused on TypeScript"` or `"帮我新建一个技术官"`), or click `+` → **New Specialist Bot** to define name, role, tone, routing keywords, engine, model, and sandbox mode.
2. **Manual Group Chats**: Click `+` → **New Group Chat** to pick members (Chief + any created specialists) and discuss topics with `@mentions`.
3. **Parallel Delegation**: When multiple specialists exist, Chief can dispatch 1 to 3 relevant specialists in parallel, track progress live, and synthesize their findings.
4. **Dual Engines (Cloud ACP + Local OpenAI API)**: Click the header model pill or open the Inspector drawer (`Settings / Routing`) to switch a bot between Official Antigravity ACP (`agy acp --stdio`) models and a local OpenAI-compatible endpoint (`oMLX`, `LM Studio`, `Ollama`, or custom Base URL + optional API key).
