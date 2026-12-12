package com.nexustools.knode.aitooling.config

import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.codecs.BinaryValue

/**
 * Root AI tooling configuration matching `@nexustools/aitooling`'s `AppConfig`, with [BinaryValue] codec.
 */
data class AppConfig(
    val activeProvider: String = "",
    val openai: OpenAIConfig = OpenAIConfig(),
    val claude: ClaudeConfig = ClaudeConfig(),
    val gemini: GeminiConfig = GeminiConfig(),
    val grok: GrokConfig = GrokConfig(),
    val customOpenAI: CustomProviderSelection = CustomProviderSelection(),
    val customClaude: CustomProviderSelection = CustomProviderSelection(),
    val customOpenAITargets: List<CustomTargetEntry> = emptyList(),
    val customClaudeTargets: List<CustomTargetEntry> = emptyList(),
    val lmStudioTarget: CustomTargetEntry = DEFAULT_LM_STUDIO_TARGET,
    val lmStudioModelContextSizes: Map<String, Int> = emptyMap(),
    val customPricing: Map<String, ModelPricing> = emptyMap(),
    val openProjects: List<SavedProjectSession> = emptyList(),
    val defaultReasoningLevel: AiReasoningLevel = AiReasoningLevel.MEDIUM,
    val extra: Map<String, BinaryValue> = emptyMap()
) {
    fun activeProviderType(): ProviderType? = ProviderType.fromWireId(activeProvider)

    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>()
        for ((k, v) in extra) {
            fields[k] = v
        }
        fields["activeProvider"] = BinaryValue.ofString(activeProvider)
        fields["defaultReasoningLevel"] = BinaryValue.ofString(defaultReasoningLevel.wireValue)
        fields["openai"] = BinaryValue.ofObject(
            linkedMapOf<String, BinaryValue>(
                "apiKey" to BinaryValue.ofString(openai.apiKey),
                "model" to BinaryValue.ofString(openai.model)
            ).apply {
                openai.thinkingBudgetTokens?.let { put("thinkingBudgetTokens", BinaryValue.ofInt(it)) }
            }
        )
        fields["claude"] = BinaryValue.ofObject(
            linkedMapOf<String, BinaryValue>(
                "apiKey" to BinaryValue.ofString(claude.apiKey),
                "model" to BinaryValue.ofString(claude.model)
            ).apply {
                claude.thinkingBudgetTokens?.let { put("thinkingBudgetTokens", BinaryValue.ofInt(it)) }
            }
        )
        fields["gemini"] = BinaryValue.ofObject(
            linkedMapOf<String, BinaryValue>(
                "apiKey" to BinaryValue.ofString(gemini.apiKey),
                "model" to BinaryValue.ofString(gemini.model)
            ).apply {
                gemini.oauthTokens?.let { tokens ->
                    val tokenFields = linkedMapOf<String, BinaryValue>()
                    tokens.accessToken?.let { tokenFields["access_token"] = BinaryValue.ofString(it) }
                    tokens.refreshToken?.let { tokenFields["refresh_token"] = BinaryValue.ofString(it) }
                    tokens.expiryDate?.let { tokenFields["expiry_date"] = BinaryValue.ofLong(it) }
                    put("oauthTokens", BinaryValue.ofObject(tokenFields))
                }
            }
        )
        fields["grok"] = BinaryValue.ofObject(
            linkedMapOf(
                "apiKey" to BinaryValue.ofString(grok.apiKey),
                "model" to BinaryValue.ofString(grok.model)
            )
        )
        fields["customOpenAI"] = BinaryValue.ofObject(
            mapOf("activeTargetId" to BinaryValue.ofString(customOpenAI.activeTargetId))
        )
        fields["customClaude"] = BinaryValue.ofObject(
            mapOf("activeTargetId" to BinaryValue.ofString(customClaude.activeTargetId))
        )
        fields["customOpenAITargets"] = BinaryValue.ofArray(customOpenAITargets.map(::encodeTarget))
        fields["customClaudeTargets"] = BinaryValue.ofArray(customClaudeTargets.map(::encodeTarget))
        fields["lmStudioTarget"] = encodeTarget(lmStudioTarget)
        fields["lmStudioModelContextSizes"] = BinaryValue.ofObject(
            lmStudioModelContextSizes.mapValues { BinaryValue.ofInt(it.value) }
        )
        fields["customPricing"] = BinaryValue.ofObject(
            customPricing.mapValues { (_, pricing) ->
                BinaryValue.ofObject(
                    linkedMapOf(
                        "inputCostPer1M" to BinaryValue.ofDouble(pricing.inputCostPer1M),
                        "outputCostPer1M" to BinaryValue.ofDouble(pricing.outputCostPer1M)
                    )
                )
            }
        )
        fields["openProjects"] = BinaryValue.ofArray(openProjects.map(::encodeProject))
        return BinaryValue.ofObject(fields)
    }

    companion object {
        val DEFAULT_LM_STUDIO_TARGET: CustomTargetEntry = CustomTargetEntry(
            id = "",
            label = "",
            baseUrl = "",
            apiKey = "",
            model = "",
            contextWindow = 16384,
            inputCostPer1M = 0.0,
            outputCostPer1M = 0.0
        )

        private val KNOWN_KEYS = setOf(
            "activeProvider",
            "defaultReasoningLevel",
            "defaultModel",
            "openai",
            "claude",
            "gemini",
            "grok",
            "customOpenAI",
            "customClaude",
            "customOpenAITargets",
            "customClaudeTargets",
            "lmStudioTarget",
            "lmStudioModelContextSizes",
            "customPricing",
            "openProjects"
        )

        fun fromBinaryValue(value: BinaryValue): AppConfig {
            if (!value.isObject && !value.isMap) return AppConfig()
            val defaults = AppConfig()
            val entries = value.mapEntries

            val activeProvider = entries["activeProvider"]?.asString() ?: defaults.activeProvider
            val reasoning = AiReasoningLevel.fromWireValue(entries["defaultReasoningLevel"]?.asString())
                ?: defaults.defaultReasoningLevel

            val openaiVal = entries["openai"]
            val openai = if (openaiVal != null && (openaiVal.isObject || openaiVal.isMap)) {
                OpenAIConfig(
                    apiKey = openaiVal["apiKey"]?.asString() ?: defaults.openai.apiKey,
                    model = openaiVal["model"]?.asString() ?: defaults.openai.model,
                    thinkingBudgetTokens = openaiVal["thinkingBudgetTokens"]?.let {
                        if (it.isNull) null else it.asInt()
                    } ?: defaults.openai.thinkingBudgetTokens
                )
            } else {
                defaults.openai
            }

            val claudeVal = entries["claude"]
            val claude = if (claudeVal != null && (claudeVal.isObject || claudeVal.isMap)) {
                ClaudeConfig(
                    apiKey = claudeVal["apiKey"]?.asString() ?: defaults.claude.apiKey,
                    model = claudeVal["model"]?.asString() ?: defaults.claude.model,
                    thinkingBudgetTokens = claudeVal["thinkingBudgetTokens"]?.let {
                        if (it.isNull) null else it.asInt()
                    } ?: defaults.claude.thinkingBudgetTokens
                )
            } else {
                defaults.claude
            }

            val geminiVal = entries["gemini"]
            val gemini = if (geminiVal != null && (geminiVal.isObject || geminiVal.isMap)) {
                val tokensVal = geminiVal["oauthTokens"]
                val tokens = if (tokensVal != null && (tokensVal.isObject || tokensVal.isMap)) {
                    val access = tokensVal["access_token"]?.asString()
                    val refresh = tokensVal["refresh_token"]?.asString()
                    val expiry = tokensVal["expiry_date"]?.let { if (it.isNull) null else it.asLong() }
                    if (access == null && refresh == null && expiry == null) null
                    else GeminiOAuthTokens(accessToken = access, refreshToken = refresh, expiryDate = expiry)
                } else {
                    null
                }
                GeminiConfig(
                    apiKey = geminiVal["apiKey"]?.asString() ?: defaults.gemini.apiKey,
                    model = geminiVal["model"]?.asString() ?: defaults.gemini.model,
                    oauthTokens = tokens
                )
            } else {
                defaults.gemini
            }

            val grokVal = entries["grok"]
            val grok = if (grokVal != null && (grokVal.isObject || grokVal.isMap)) {
                GrokConfig(
                    apiKey = grokVal["apiKey"]?.asString() ?: defaults.grok.apiKey,
                    model = grokVal["model"]?.asString() ?: defaults.grok.model
                )
            } else {
                defaults.grok
            }

            val customOpenAI = entries["customOpenAI"]?.let {
                CustomProviderSelection(activeTargetId = it["activeTargetId"]?.asString() ?: "")
            } ?: defaults.customOpenAI

            val customClaude = entries["customClaude"]?.let {
                CustomProviderSelection(activeTargetId = it["activeTargetId"]?.asString() ?: "")
            } ?: defaults.customClaude

            val customOpenAITargets = entries["customOpenAITargets"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.map(::decodeTarget)
                ?: defaults.customOpenAITargets

            val customClaudeTargets = entries["customClaudeTargets"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.map(::decodeTarget)
                ?: defaults.customClaudeTargets

            val lmStudioTarget = entries["lmStudioTarget"]
                ?.takeIf { it.isObject || it.isMap }
                ?.let { decodeTarget(it, DEFAULT_LM_STUDIO_TARGET) }
                ?: defaults.lmStudioTarget

            val lmStudioSizes = entries["lmStudioModelContextSizes"]
                ?.takeIf { it.isObject || it.isMap }
                ?.mapEntries
                ?.mapValues { it.value.asInt() }
                ?: defaults.lmStudioModelContextSizes

            val customPricing = decodePricing(entries["customPricing"]) ?: defaults.customPricing

            val openProjects = entries["openProjects"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.map(::decodeProject)
                ?: defaults.openProjects

            val extra = LinkedHashMap<String, BinaryValue>()
            for ((k, v) in entries) {
                if (k !in KNOWN_KEYS) {
                    extra[k] = v
                }
            }

            return AppConfig(
                activeProvider = activeProvider,
                openai = openai,
                claude = claude,
                gemini = gemini,
                grok = grok,
                customOpenAI = customOpenAI,
                customClaude = customClaude,
                customOpenAITargets = customOpenAITargets,
                customClaudeTargets = customClaudeTargets,
                lmStudioTarget = lmStudioTarget,
                lmStudioModelContextSizes = lmStudioSizes,
                customPricing = customPricing,
                openProjects = openProjects,
                defaultReasoningLevel = reasoning,
                extra = extra
            )
        }

        private fun encodeTarget(entry: CustomTargetEntry): BinaryValue = BinaryValue.ofObject(
            linkedMapOf<String, BinaryValue>(
                "id" to BinaryValue.ofString(entry.id),
                "label" to BinaryValue.ofString(entry.label),
                "baseUrl" to BinaryValue.ofString(entry.baseUrl),
                "apiKey" to BinaryValue.ofString(entry.apiKey),
                "model" to BinaryValue.ofString(entry.model)
            ).apply {
                entry.contextWindow?.let { put("contextWindow", BinaryValue.ofInt(it)) }
                entry.inputCostPer1M?.let { put("inputCostPer1M", BinaryValue.ofDouble(it)) }
                entry.outputCostPer1M?.let { put("outputCostPer1M", BinaryValue.ofDouble(it)) }
            }
        )

        private fun decodeTarget(
            v: BinaryValue,
            fallback: CustomTargetEntry = CustomTargetEntry()
        ): CustomTargetEntry = CustomTargetEntry(
            id = v["id"]?.asString() ?: fallback.id,
            label = v["label"]?.asString() ?: fallback.label,
            baseUrl = v["baseUrl"]?.asString() ?: fallback.baseUrl,
            apiKey = v["apiKey"]?.asString() ?: fallback.apiKey,
            model = v["model"]?.asString() ?: fallback.model,
            contextWindow = v["contextWindow"]?.let { if (it.isNull) null else it.asInt() } ?: fallback.contextWindow,
            inputCostPer1M = v["inputCostPer1M"]?.let { if (it.isNull) null else it.asDouble() } ?: fallback.inputCostPer1M,
            outputCostPer1M = v["outputCostPer1M"]?.let { if (it.isNull) null else it.asDouble() } ?: fallback.outputCostPer1M
        )

        private fun decodePricing(v: BinaryValue?): Map<String, ModelPricing>? {
            if (v == null || v.isNull) return null
            if (v.isObject || v.isMap) {
                val out = LinkedHashMap<String, ModelPricing>()
                for ((modelId, entry) in v.mapEntries) {
                    if (entry.isObject || entry.isMap) {
                        out[modelId] = ModelPricing(
                            inputCostPer1M = entry["inputCostPer1M"]?.asDouble() ?: 0.0,
                            outputCostPer1M = entry["outputCostPer1M"]?.asDouble() ?: 0.0
                        )
                    }
                }
                return out
            }
            if (v.isArray) {
                val out = LinkedHashMap<String, ModelPricing>()
                for (item in v.arrayElements) {
                    val modelId = item["model"]?.asString()?.trim().orEmpty()
                    if (modelId.isNotEmpty()) {
                        out[modelId] = ModelPricing(
                            inputCostPer1M = item["inputCostPer1M"]?.asDouble() ?: 0.0,
                            outputCostPer1M = item["outputCostPer1M"]?.asDouble() ?: 0.0
                        )
                    }
                }
                return out
            }
            return null
        }

        private fun encodeProject(project: SavedProjectSession): BinaryValue = BinaryValue.ofObject(
            linkedMapOf<String, BinaryValue>(
                "id" to BinaryValue.ofString(project.id),
                "title" to BinaryValue.ofString(project.title),
                "folderPath" to BinaryValue.ofString(project.folderPath),
                "isSSH" to BinaryValue.ofBoolean(project.isSSH)
            ).apply {
                project.sshConfig?.let { ssh ->
                    put(
                        "sshConfig",
                        BinaryValue.ofObject(
                            linkedMapOf(
                                "host" to BinaryValue.ofString(ssh.host),
                                "port" to BinaryValue.ofInt(ssh.port),
                                "username" to BinaryValue.ofString(ssh.username),
                                "auth" to BinaryValue.ofString(ssh.auth),
                                "remotePath" to BinaryValue.ofString(ssh.remotePath)
                            )
                        )
                    )
                }
            }
        )

        private fun decodeProject(v: BinaryValue): SavedProjectSession {
            val sshVal = v["sshConfig"]
            val sshConfig = if (sshVal != null && (sshVal.isObject || sshVal.isMap)) {
                SshSessionConfig(
                    host = sshVal["host"]?.asString() ?: "",
                    port = sshVal["port"]?.asInt() ?: 22,
                    username = sshVal["username"]?.asString() ?: "",
                    auth = sshVal["auth"]?.asString() ?: "",
                    remotePath = sshVal["remotePath"]?.asString() ?: ""
                )
            } else {
                null
            }
            return SavedProjectSession(
                id = v["id"]?.asString() ?: "",
                title = v["title"]?.asString() ?: "",
                folderPath = v["folderPath"]?.asString() ?: "",
                isSSH = v["isSSH"]?.asBoolean() ?: false,
                sshConfig = sshConfig
            )
        }
    }
}
