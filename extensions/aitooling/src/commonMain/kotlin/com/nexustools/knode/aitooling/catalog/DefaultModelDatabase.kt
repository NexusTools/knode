package com.nexustools.knode.aitooling.catalog

/**
 * Default per-provider model catalog mirrored verbatim from `@nexustools/aitooling`.
 */
val defaultModelDatabase: Map<String, List<ModelInfo>> = mapOf(
    "openai" to listOf(
        ModelInfo(
            id = "gpt-6-astra",
            name = "GPT-6 Astra (1.05M Context | $10.00/$50.00 MTok)",
            contextWindow = 1050000,
            maxOutputTokens = 128000,
            inputCostPer1M = 10.00,
            outputCostPer1M = 50.00,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high", "xhigh", "max"),
                default = "medium"
            ),
            description = "Ultra-high intelligence frontier model."
        ),
        ModelInfo(
            id = "gpt-6.1-sol",
            name = "GPT-6.1 Sol (1.05M Context | $2.00/$10.00 MTok)",
            contextWindow = 1050000,
            maxOutputTokens = 128000,
            inputCostPer1M = 2.00,
            outputCostPer1M = 10.00,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high", "xhigh", "max"),
                default = "medium"
            ),
            description = "Balanced frontier reasoning and execution model."
        ),
        ModelInfo(
            id = "gpt-6-luna",
            name = "GPT-6 Luna (1.05M Context | $0.10/$0.50 MTok)",
            contextWindow = 1050000,
            maxOutputTokens = 128000,
            inputCostPer1M = 0.10,
            outputCostPer1M = 0.50,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("none", "low", "medium", "high", "xhigh", "max"),
                default = "none"
            ),
            description = "High-speed, low-cost frontier model."
        ),
        ModelInfo(
            id = "gpt-4o",
            name = "GPT-4o (128k Context | $2.50/$10.00 MTok)",
            contextWindow = 128000,
            maxOutputTokens = 16384,
            inputCostPer1M = 2.50,
            outputCostPer1M = 10.00,
            description = "Multimodal flagship model."
        ),
        ModelInfo(
            id = "gpt-4o-mini",
            name = "GPT-4o Mini (128k Context | $0.15/$0.60 MTok)",
            contextWindow = 128000,
            maxOutputTokens = 16384,
            inputCostPer1M = 0.15,
            outputCostPer1M = 0.60,
            description = "Fast, economical multimodal model."
        ),
        ModelInfo(
            id = "o3-mini",
            name = "o3-mini (200k Context | $1.10/$4.40 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 100000,
            inputCostPer1M = 1.10,
            outputCostPer1M = 4.40,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Reasoning model for math, coding, and science."
        ),
        ModelInfo(
            id = "o1",
            name = "o1 (200k Context | $15.00/$60.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 100000,
            inputCostPer1M = 15.00,
            outputCostPer1M = 60.00,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Deep reasoning model for high complexity."
        )
    ),
    "claude" to listOf(
        ModelInfo(
            id = "claude-opus-4-8",
            name = "Claude Opus 4.8 (200k Context | $15.00/$75.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 128000,
            inputCostPer1M = 15.00,
            outputCostPer1M = 75.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Deep analytical and research reasoning model."
        ),
        ModelInfo(
            id = "claude-sonnet-5",
            name = "Claude Sonnet 5 (200k Context | $3.00/$15.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 128000,
            inputCostPer1M = 3.00,
            outputCostPer1M = 15.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Next-gen flagship software engineering model."
        ),
        ModelInfo(
            id = "claude-haiku-5-5",
            name = "Claude Haiku 5.5 (1M Context | $0.10/$0.50 MTok)",
            contextWindow = 1000000,
            maxOutputTokens = 128000,
            inputCostPer1M = 0.10,
            outputCostPer1M = 0.50,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Ultra-fast 1M context model with adaptive thinking."
        ),
        ModelInfo(
            id = "claude-3-7-sonnet-latest",
            name = "Claude 3.7 Sonnet (200k Context | $3.00/$15.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 128000,
            inputCostPer1M = 3.00,
            outputCostPer1M = 15.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinking.type",
                supportedValues = listOf("adaptive", "low", "medium", "high"),
                default = "adaptive"
            ),
            description = "Hybrid reasoning model with extended thinking budget."
        ),
        ModelInfo(
            id = "claude-3-5-sonnet-20241022",
            name = "Claude 3.5 Sonnet (200k Context | $3.00/$15.00 MTok)",
            contextWindow = 200000,
            maxOutputTokens = 8192,
            inputCostPer1M = 3.00,
            outputCostPer1M = 15.00,
            description = "Industry standard for coding and general tasks."
        )
    ),
    "gemini" to listOf(
        ModelInfo(
            id = "gemini-3.8-flash",
            name = "Gemini 3.8 Flash (1.05M Context | $0.75/$3.75 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.75,
            outputCostPer1M = 3.75,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "high"
            ),
            description = "Next-gen multimodal reasoning Flash model."
        ),
        ModelInfo(
            id = "gemini-3.7-flash",
            name = "Gemini 3.7 Flash (1.05M Context | $0.75/$3.75 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.75,
            outputCostPer1M = 3.75,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Multimodal Flash model with thinking level controls."
        ),
        ModelInfo(
            id = "gemini-3.6-flash",
            name = "Gemini 3.6 Flash (1.05M Context | $0.75/$3.75 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.75,
            outputCostPer1M = 3.75,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Fast reasoning Flash model."
        ),
        ModelInfo(
            id = "gemini-3.5-flash-lite",
            name = "Gemini 3.5 Flash-Lite (1.05M Context | $0.25/$1.25 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.25,
            outputCostPer1M = 1.25,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium"),
                default = "low"
            ),
            description = "Lightweight, ultra-fast Flash model."
        ),
        ModelInfo(
            id = "gemini-2.5-flash",
            name = "Gemini 2.5 Flash (1.05M Context | $0.075/$0.30 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.075,
            outputCostPer1M = 0.30,
            description = "1M Context high-speed model."
        ),
        ModelInfo(
            id = "gemini-2.5-pro",
            name = "Gemini 2.5 Pro (2.1M Context | $1.25/$5.00 MTok)",
            contextWindow = 2097152,
            maxOutputTokens = 65536,
            inputCostPer1M = 1.25,
            outputCostPer1M = 5.00,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "high"
            ),
            description = "2M Context reasoning model."
        )
    ),
    "gemini-googleone" to listOf(
        ModelInfo(
            id = "gemini-3.6-flash",
            name = "Gemini 3.6 Flash (Google One Subscription | $0.00001 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.00001,
            outputCostPer1M = 0.00001,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "medium"
            ),
            description = "Included with Google One subscription for AI Code APIs."
        ),
        ModelInfo(
            id = "gemini-3.5-flash-lite",
            name = "Gemini 3.5 Flash-Lite (Google One Subscription | $0.00001 MTok)",
            contextWindow = 1048576,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.00001,
            outputCostPer1M = 0.00001,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium"),
                default = "low"
            ),
            description = "Included lightweight model with Google One subscription."
        ),
        ModelInfo(
            id = "gemini-3.1-pro-preview",
            name = "Gemini 3.1 Pro Preview (Google One Subscription | $0.00001 MTok)",
            contextWindow = 2097152,
            maxOutputTokens = 65536,
            inputCostPer1M = 0.00001,
            outputCostPer1M = 0.00001,
            thinking = ModelThinkingConfig(
                parameterName = "thinkingConfig.thinkingLevel",
                supportedValues = listOf("low", "medium", "high"),
                default = "high"
            ),
            description = "High-reasoning Pro model included with Google One subscription."
        )
    ),
    "grok" to listOf(
        ModelInfo(
            id = "grok-4.7",
            name = "Grok 4.7 (500k Context | $2.00/$6.00 MTok | $0.50 Cached)",
            contextWindow = 500000,
            maxOutputTokens = 65536,
            inputCostPer1M = 2.00,
            outputCostPer1M = 6.00,
            cachedInputCostPer1M = 0.50,
            thinking = ModelThinkingConfig(
                parameterName = "reasoning.effort",
                supportedValues = listOf("low", "medium", "high", "xhigh"),
                default = "high"
            ),
            description = "xAI 500k context flagship reasoning model."
        ),
        ModelInfo(
            id = "grok-2",
            name = "Grok-2 (128k Context | $2.00/$10.00 MTok)",
            contextWindow = 128000,
            maxOutputTokens = 16384,
            inputCostPer1M = 2.00,
            outputCostPer1M = 10.00,
            description = "xAI flagship intelligence model."
        )
    ),
    "custom-openai" to listOf(
        ModelInfo(
            id = "local-model",
            name = "Local Model (LM Studio / Ollama / LocalAI)",
            contextWindow = 32768,
            inputCostPer1M = 0.00,
            outputCostPer1M = 0.00,
            description = "Locally running OpenAI-compatible model."
        )
    ),
    "custom-claude" to listOf(
        ModelInfo(
            id = "custom-claude",
            name = "Custom Claude Model",
            contextWindow = 100000,
            inputCostPer1M = 0.00,
            outputCostPer1M = 0.00,
            description = "Custom Anthropic-compatible target."
        )
    ),
    "lmstudio" to listOf(
        ModelInfo(
            id = "local-model",
            name = "Local Model (LM Studio)",
            contextWindow = 32768,
            inputCostPer1M = 0.00,
            outputCostPer1M = 0.00,
            description = "Locally running model via LM Studio."
        )
    )
)
