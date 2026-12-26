# @nexustools/aitooling

Modular multi-provider agentic AI framework, two-tier adaptive-thinking orchestrator, Antigravity-style multi-subagent coordinator, MCP client/server, and streaming wire primitives for KNode multiplatform targets.

## Modules

- `:extensions:aitooling:common` — Core config, schema, catalog, cost calculator, `AiProviderRegistry`, shared wire helpers (`OpenAiWire`, `SseLineReader`, `WireJsonSupport`), MCP client/server, two-tier orchestrator, and multi-subagent coordination engine.
- `:extensions:aitooling:openai` — OpenAI and custom OpenAI-compatible provider plugin (`OpenAiProviderPlugin.register()`).
- `:extensions:aitooling:claude` — Anthropic Claude and custom Anthropic-compatible provider plugin (`ClaudeAiProviderPlugin.register()`).
- `:extensions:aitooling:gemini` — Google Gemini API-key provider plugin (`GeminiAiProviderPlugin.register()`).
- `:extensions:aitooling:grok` — xAI Grok provider plugin (`GrokAiProviderPlugin.register()`).
- `:extensions:aitooling:lmstudio` — LM Studio local server provider plugin (`LmStudioAiProviderPlugin.register()`).
- `:extensions:aitooling:antigravity` — Antigravity ConversationService Connect HTTP+JSON, CLI (`agy`), and Python SDK bridges (`AntigravityAiProviderPlugin.register()`).
- `:extensions:aitooling:copilot` — VS Code GitHub Copilot Chat Device Flow auth, session token manager, and chat/models provider plugin (`CopilotAiProviderPlugin.register()`).
