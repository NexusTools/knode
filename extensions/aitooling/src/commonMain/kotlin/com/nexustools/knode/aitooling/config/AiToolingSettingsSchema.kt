package com.nexustools.knode.aitooling.config

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.session.AiProviderSelectOptions
import com.nexustools.knode.aitooling.session.DEFAULT_REASONING_LEVEL_OPTIONS
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.schema.DoubleFieldSpec
import com.nexustools.knode.schema.IntFieldSpec
import com.nexustools.knode.schema.ObjectListFieldSpec
import com.nexustools.knode.schema.ObjectSchema
import com.nexustools.knode.schema.SchemaAsyncResult
import com.nexustools.knode.schema.SchemaCondition
import com.nexustools.knode.schema.SchemaConstraintTarget
import com.nexustools.knode.schema.SchemaDescriptor
import com.nexustools.knode.schema.SchemaEvalContext
import com.nexustools.knode.schema.SchemaFilterValue
import com.nexustools.knode.schema.SchemaGroupSpec
import com.nexustools.knode.schema.SchemaJsonCodec
import com.nexustools.knode.schema.SchemaNode
import com.nexustools.knode.schema.SchemaOption
import com.nexustools.knode.schema.SchemaOptionResolver
import com.nexustools.knode.schema.SchemaReactiveRule
import com.nexustools.knode.schema.SchemaRegistry
import com.nexustools.knode.schema.SchemaSectionSpec
import com.nexustools.knode.schema.SchemaValidator
import com.nexustools.knode.schema.SchemaValueCodec
import com.nexustools.knode.schema.SchemaWidgetHint
import com.nexustools.knode.schema.SelectFieldSpec
import com.nexustools.knode.schema.StringFieldSpec
import com.nexustools.knode.schema.dsl.objectSchema
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * Single-source-of-truth `:extensions:schema` descriptor and [ObjectSchema] for AI provider
 * settings, automatically registered on [SchemaRegistry] under [SCHEMA_ID].
 */
object AiToolingSettingsSchema : SchemaDescriptor<AppConfig> {
    const val SCHEMA_ID = "knode.aitooling.settings"

    private val urlValidator = SchemaValidator.Custom(
        message = "Base URL must start with http:// or https://"
    ) { value, _ ->
        val s = value?.toString()?.trim().orEmpty()
        s.isEmpty() || s.startsWith("http://") || s.startsWith("https://")
    }

    private fun buildTargetItemSchema(idPrefix: String): ObjectSchema = objectSchema(
        id = idPrefix,
        title = "Custom Target"
    ) {
        stringField("id", label = "Target ID", required = true)
        stringField("label", label = "Display Label")
        stringField(
            "baseUrl",
            label = "Base URL",
            placeholder = "http://localhost:1234/v1",
            required = true,
            validators = listOf(urlValidator)
        )
        stringField(
            "apiKey",
            label = "API Key",
            secret = true,
            widgetHint = SchemaWidgetHint.SECRET
        )
        stringField("model", label = "Model")
        intField("contextWindow", label = "Context Window", defaultValue = 16384, min = 1)
        doubleField("inputCostPer1M", label = "Input Cost ($ / 1M tokens)", defaultValue = 0.0, min = 0.0)
        doubleField("outputCostPer1M", label = "Output Cost ($ / 1M tokens)", defaultValue = 0.0, min = 0.0)
    }

    private fun buildPricingItemSchema(): ObjectSchema = objectSchema(
        id = "knode.aitooling.pricing_override",
        title = "Model Pricing Override"
    ) {
        stringField("model", label = "Model ID", required = true)
        doubleField("inputCostPer1M", label = "Input Cost ($ / 1M tokens)", defaultValue = 0.0, min = 0.0)
        doubleField("outputCostPer1M", label = "Output Cost ($ / 1M tokens)", defaultValue = 0.0, min = 0.0)
    }

    override val schema: ObjectSchema = ObjectSchema(
        id = SCHEMA_ID,
        title = "AI Tooling Settings",
        description = "Multi-provider AI model, credential, endpoint, reasoning, and pricing settings.",
        sections = listOf(
            SchemaSectionSpec("general", "Provider & Model"),
            SchemaSectionSpec("credentials", "Credentials & Endpoint"),
            SchemaSectionSpec("custom_targets", "Custom Targets"),
            SchemaSectionSpec("pricing", "Pricing Overrides")
        ),
        reactiveRules = listOf(
            SchemaReactiveRule(
                targetPath = "defaultModel",
                targetConstraint = SchemaConstraintTarget.DEFAULT_VALUE,
                sourcePaths = listOf("activeProvider"),
                syncEvaluator = { ctx -> defaultModelForProvider(ctx.getString("activeProvider")) }
            )
        ),
        nodes = listOf(
            SelectFieldSpec(
                key = "activeProvider",
                label = "Active AI Provider",
                defaultValue = "",
                optionsProvider = { _ -> resolveProviderOptions() },
                allowUnlistedSavedValue = true,
                sectionId = "general",
                fullWidth = true
            ),
            SelectFieldSpec(
                key = "defaultModel",
                label = "Default Model",
                defaultValue = "",
                optionsProvider = { ctx -> resolveSyncModelOptions(ctx) },
                asyncOptionsLoader = { ctx, filters -> loadAsyncModelOptions(ctx, filters) },
                searchable = true,
                allowUnlistedSavedValue = true,
                queryFilterRefs = mapOf(
                    "provider" to SchemaFilterValue.FieldRef("activeProvider", required = false)
                ),
                placeholder = "Select or enter a model ID",
                sectionId = "general",
                fullWidth = true
            ),
            SelectFieldSpec(
                key = "defaultReasoningLevel",
                label = "Default Reasoning Level",
                defaultValue = AiReasoningLevel.MEDIUM.wireValue,
                staticOptions = DEFAULT_REASONING_LEVEL_OPTIONS.map {
                    SchemaOption(value = it.level.wireValue, label = it.title)
                },
                sectionId = "general"
            ),
            SchemaGroupSpec(
                key = "openai",
                label = "OpenAI",
                sectionId = "credentials",
                visibleWhen = SchemaCondition.Equals("activeProvider", "openai"),
                children = listOf(
                    StringFieldSpec(
                        key = "apiKey",
                        label = "OpenAI API Key",
                        secret = true,
                        widgetHint = SchemaWidgetHint.SECRET,
                        placeholder = "sk-..."
                    ),
                    StringFieldSpec(
                        key = "model",
                        label = "OpenAI Model",
                        defaultValue = "gpt-4o",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    ),
                    IntFieldSpec(
                        key = "thinkingBudgetTokens",
                        label = "Thinking Budget Tokens",
                        defaultValue = 2048,
                        min = 0
                    )
                )
            ),
            SchemaGroupSpec(
                key = "claude",
                label = "Anthropic Claude",
                sectionId = "credentials",
                visibleWhen = SchemaCondition.Equals("activeProvider", "claude"),
                children = listOf(
                    StringFieldSpec(
                        key = "apiKey",
                        label = "Anthropic API Key",
                        secret = true,
                        widgetHint = SchemaWidgetHint.SECRET,
                        placeholder = "sk-ant-..."
                    ),
                    StringFieldSpec(
                        key = "model",
                        label = "Claude Model",
                        defaultValue = "claude-3-5-sonnet-20241022",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    ),
                    IntFieldSpec(
                        key = "thinkingBudgetTokens",
                        label = "Thinking Budget Tokens",
                        defaultValue = 2048,
                        min = 0
                    )
                )
            ),
            SchemaGroupSpec(
                key = "gemini",
                label = "Google Gemini",
                sectionId = "credentials",
                visibleWhen = SchemaCondition.In("activeProvider", listOf("gemini", "gemini-googleone")),
                children = listOf(
                    StringFieldSpec(
                        key = "apiKey",
                        label = "Gemini API Key",
                        secret = true,
                        widgetHint = SchemaWidgetHint.SECRET,
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "gemini")
                    ),
                    StringFieldSpec(
                        key = "model",
                        label = "Gemini Model",
                        defaultValue = "gemini-2.5-flash",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    ),
                    SchemaGroupSpec(
                        key = "oauthTokens",
                        label = "Google OAuth Tokens",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "gemini-googleone"),
                        children = listOf(
                            StringFieldSpec(
                                key = "access_token",
                                label = "OAuth Access Token",
                                secret = true,
                                widgetHint = SchemaWidgetHint.SECRET
                            ),
                            StringFieldSpec(
                                key = "refresh_token",
                                label = "OAuth Refresh Token",
                                secret = true,
                                widgetHint = SchemaWidgetHint.SECRET
                            ),
                            IntFieldSpec(
                                key = "expiry_date",
                                label = "OAuth Expiry (Epoch ms)",
                                isLong = true,
                                defaultLongValue = 0L,
                                min = 0
                            )
                        )
                    )
                )
            ),
            SchemaGroupSpec(
                key = "grok",
                label = "xAI Grok",
                sectionId = "credentials",
                visibleWhen = SchemaCondition.Equals("activeProvider", "grok"),
                children = listOf(
                    StringFieldSpec(
                        key = "apiKey",
                        label = "xAI Grok API Key",
                        secret = true,
                        widgetHint = SchemaWidgetHint.SECRET
                    ),
                    StringFieldSpec(
                        key = "model",
                        label = "Grok Model",
                        defaultValue = "grok-2",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    )
                )
            ),
            SchemaGroupSpec(
                key = "lmStudioTarget",
                label = "LM Studio Local Server",
                sectionId = "credentials",
                visibleWhen = SchemaCondition.Equals("activeProvider", "lmstudio"),
                children = listOf(
                    StringFieldSpec(
                        key = "id",
                        label = "Target ID",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    ),
                    StringFieldSpec(
                        key = "label",
                        label = "Display Label",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    ),
                    StringFieldSpec(
                        key = "baseUrl",
                        label = "LM Studio Base URL",
                        placeholder = "http://localhost:1234",
                        validators = listOf(urlValidator)
                    ),
                    StringFieldSpec(
                        key = "apiKey",
                        label = "API Key (Optional)",
                        secret = true,
                        widgetHint = SchemaWidgetHint.SECRET
                    ),
                    StringFieldSpec(
                        key = "model",
                        label = "LM Studio Model",
                        visibleWhen = SchemaCondition.Equals(".activeProvider", "__internal_hidden__")
                    ),
                    IntFieldSpec(
                        key = "contextWindow",
                        label = "Context Window",
                        defaultValue = 16384,
                        min = 1
                    ),
                    DoubleFieldSpec(
                        key = "inputCostPer1M",
                        label = "Input Cost ($ / 1M tokens)",
                        defaultValue = 0.0,
                        min = 0.0
                    ),
                    DoubleFieldSpec(
                        key = "outputCostPer1M",
                        label = "Output Cost ($ / 1M tokens)",
                        defaultValue = 0.0,
                        min = 0.0
                    )
                )
            ),
            SchemaGroupSpec(
                key = "customOpenAI",
                label = "Custom OpenAI Selection",
                sectionId = "custom_targets",
                visibleWhen = SchemaCondition.Equals("activeProvider", "custom-openai"),
                children = listOf(
                    StringFieldSpec(key = "activeTargetId", label = "Active Custom OpenAI Target ID")
                )
            ),
            ObjectListFieldSpec(
                key = "customOpenAITargets",
                label = "Custom OpenAI-Compatible Targets",
                itemSchema = buildTargetItemSchema("knode.aitooling.custom_openai_target"),
                addButtonText = "Add Custom OpenAI Target",
                sectionId = "custom_targets",
                visibleWhen = SchemaCondition.Equals("activeProvider", "custom-openai")
            ),
            SchemaGroupSpec(
                key = "customClaude",
                label = "Custom Claude Selection",
                sectionId = "custom_targets",
                visibleWhen = SchemaCondition.Equals("activeProvider", "custom-claude"),
                children = listOf(
                    StringFieldSpec(key = "activeTargetId", label = "Active Custom Claude Target ID")
                )
            ),
            ObjectListFieldSpec(
                key = "customClaudeTargets",
                label = "Custom Anthropic-Compatible Targets",
                itemSchema = buildTargetItemSchema("knode.aitooling.custom_claude_target"),
                addButtonText = "Add Custom Claude Target",
                sectionId = "custom_targets",
                visibleWhen = SchemaCondition.Equals("activeProvider", "custom-claude")
            ),
            ObjectListFieldSpec(
                key = "customPricing",
                label = "Custom Model Pricing Overrides",
                itemSchema = buildPricingItemSchema(),
                addButtonText = "Add Model Pricing",
                sectionId = "pricing"
            )
        )
    )

    val objectSchema: ObjectSchema
        get() = schema

    init {
        registerBuiltins()
    }

    fun registerBuiltins() {
        SchemaRegistry.register(this, AppConfig::class)
    }

    fun resolveProviderOptions(): List<SchemaOption> {
        val raw = listOf(SchemaOption("", "Select AI Provider...")) +
            AiProviderSelectOptions.list().map { SchemaOption(value = it.value, label = it.label) }
        return SchemaOptionResolver.transformAndPrepend(
            rawOptions = raw,
            prependNullOption = null,
            transformer = null,
            context = SchemaEvalContext()
        )
    }

    fun resolveSyncModelOptions(context: SchemaEvalContext): List<SchemaOption> {
        val provider = context.getString("activeProvider").trim()
        val rawOptions = if (provider.isEmpty()) {
            emptyList()
        } else {
            ModelCatalog.getFallbackModels(provider).map { SchemaOption(value = it.id, label = it.name) }
        }
        val currentSaved = context.getString("defaultModel").trim()
        val withSaved = if (currentSaved.isNotEmpty() && rawOptions.none { it.value == currentSaved }) {
            listOf(SchemaOption(value = currentSaved, label = "$currentSaved (Custom)")) + rawOptions
        } else {
            rawOptions
        }
        return SchemaOptionResolver.transformAndPrepend(
            rawOptions = withSaved,
            prependNullOption = null,
            transformer = null,
            context = context
        )
    }

    fun loadAsyncModelOptions(
        context: SchemaEvalContext,
        dynamicOverrides: Map<String, String>?
    ): SchemaAsyncResult<List<SchemaOption>> {
        val spec = schema.fieldsByKey["defaultModel"] as? SelectFieldSpec
        val filters = SchemaOptionResolver.resolveQueryFilters(
            queryFilterRefs = spec?.queryFilterRefs ?: emptyMap(),
            dynamicOverride = dynamicOverrides,
            context = context
        ) ?: emptyMap()

        val provider = filters["provider"]?.trim() ?: context.getString("activeProvider").trim()
        if (provider.isEmpty()) {
            return SchemaAsyncResult.resolved(emptyList())
        }

        val appConfig = fromValueMap(context.values).copy(activeProvider = provider)
        return SchemaAsyncResult.fromSuspend(CoroutineScope(Dispatchers.Default)) {
            val hostCtx = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig =
                    MultiProviderClientConfig.fromAppConfig(appConfig)
            }
            val lmClient = LmStudioAiClient(hostCtx)
            val options = if (provider == "lmstudio" || provider == "custom-openai") {
                val ids = lmClient.fetchAvailableModels()
                val fallbacksById = ModelCatalog.getFallbackModels(provider).associateBy { it.id }
                ids.distinct().map { id ->
                    val label = fallbacksById[id]?.name ?: id
                    SchemaOption(value = id, label = label)
                }
            } else {
                val models = ModelCatalog.fetchAvailableModels(
                    provider = provider,
                    apiKey = lmClient.getApiKey().takeIf { it.isNotBlank() },
                    baseUrl = lmClient.getBaseUrl().takeIf { it.isNotBlank() }
                )
                models.map { SchemaOption(value = it.id, label = it.name) }
            }

            val saved = context.getString("defaultModel").trim()
            if (saved.isNotEmpty() && options.none { it.value == saved }) {
                listOf(SchemaOption(value = saved, label = "$saved (Custom)")) + options
            } else {
                options
            }
        }
    }

    /**
     * Walks [schema] for all fields marked `secret = true` (or [SchemaWidgetHint.SECRET]),
     * returning `(redactedValues, extractedSecretsByPath)`.
     */
    fun extractSecrets(
        values: Map<String, Any?>,
        targetSchema: ObjectSchema = schema
    ): Pair<LinkedHashMap<String, Any?>, LinkedHashMap<String, String>> {
        val extracted = LinkedHashMap<String, String>()
        val redacted = redactNodes(targetSchema.nodes, values, prefix = "", secretsOut = extracted)
        return redacted to extracted
    }

    /**
     * Encodes [values] to JSON via [SchemaJsonCodec] after redacting all `secret = true` fields.
     */
    fun redactSecretsToJson(values: Map<String, Any?>, pretty: Boolean = true): String {
        val (redacted, _) = extractSecrets(values)
        return SchemaJsonCodec.encodeValues(schema, redacted, pretty = pretty)
    }

    /**
     * Hydrates all `secret = true` fields in [values] from [secretLoader], keeping any non-blank
     * inline fallback when [secretLoader] returns `null`.
     */
    suspend fun injectSecrets(
        values: Map<String, Any?>,
        secretLoader: suspend (String) -> String?,
        targetSchema: ObjectSchema = schema
    ): LinkedHashMap<String, Any?> = injectNodes(targetSchema.nodes, values, prefix = "", secretLoader = secretLoader)

    override fun defaultInstance(): AppConfig = AppConfig()

    override fun toValueMap(instance: AppConfig): Map<String, Any?> {
        val pricingList = instance.customPricing.entries.map { (modelId, pricing) ->
            linkedMapOf<String, Any?>(
                "model" to modelId,
                "inputCostPer1M" to pricing.inputCostPer1M,
                "outputCostPer1M" to pricing.outputCostPer1M
            )
        }
        return linkedMapOf(
            "activeProvider" to instance.activeProvider,
            "defaultModel" to resolveActiveModel(instance),
            "defaultReasoningLevel" to instance.defaultReasoningLevel.wireValue,
            "openai" to linkedMapOf<String, Any?>(
                "apiKey" to instance.openai.apiKey,
                "model" to instance.openai.model,
                "thinkingBudgetTokens" to (instance.openai.thinkingBudgetTokens ?: 2048)
            ),
            "claude" to linkedMapOf<String, Any?>(
                "apiKey" to instance.claude.apiKey,
                "model" to instance.claude.model,
                "thinkingBudgetTokens" to (instance.claude.thinkingBudgetTokens ?: 2048)
            ),
            "gemini" to linkedMapOf<String, Any?>(
                "apiKey" to instance.gemini.apiKey,
                "model" to instance.gemini.model,
                "oauthTokens" to linkedMapOf<String, Any?>(
                    "access_token" to instance.gemini.oauthTokens?.accessToken.orEmpty(),
                    "refresh_token" to instance.gemini.oauthTokens?.refreshToken.orEmpty(),
                    "expiry_date" to (instance.gemini.oauthTokens?.expiryDate ?: 0L)
                )
            ),
            "grok" to linkedMapOf<String, Any?>(
                "apiKey" to instance.grok.apiKey,
                "model" to instance.grok.model
            ),
            "lmStudioTarget" to targetToMap(instance.lmStudioTarget),
            "customOpenAI" to linkedMapOf<String, Any?>(
                "activeTargetId" to instance.customOpenAI.activeTargetId
            ),
            "customOpenAITargets" to instance.customOpenAITargets.map(::targetToMap),
            "customClaude" to linkedMapOf<String, Any?>(
                "activeTargetId" to instance.customClaude.activeTargetId
            ),
            "customClaudeTargets" to instance.customClaudeTargets.map(::targetToMap),
            "customPricing" to pricingList
        )
    }

    override fun fromValueMap(values: Map<String, Any?>): AppConfig {
        val coerced = SchemaValueCodec.coerceObjectValues(schema, values)
        val defaults = AppConfig()
        val activeProvider = coerced["activeProvider"]?.toString().orEmpty()
        val defaultModel = coerced["defaultModel"]?.toString()?.trim().orEmpty()
        val reasoning = AiReasoningLevel.fromWireValue(coerced["defaultReasoningLevel"]?.toString())
            ?: defaults.defaultReasoningLevel

        val openaiMap = SchemaValueCodec.coerceToMap(coerced["openai"])
        var openai = OpenAIConfig(
            apiKey = openaiMap["apiKey"]?.toString().orEmpty(),
            model = openaiMap["model"]?.toString()?.ifBlank { defaults.openai.model } ?: defaults.openai.model,
            thinkingBudgetTokens = (openaiMap["thinkingBudgetTokens"] as? Number)?.toInt()
                ?: defaults.openai.thinkingBudgetTokens
        )

        val claudeMap = SchemaValueCodec.coerceToMap(coerced["claude"])
        var claude = ClaudeConfig(
            apiKey = claudeMap["apiKey"]?.toString().orEmpty(),
            model = claudeMap["model"]?.toString()?.ifBlank { defaults.claude.model } ?: defaults.claude.model,
            thinkingBudgetTokens = (claudeMap["thinkingBudgetTokens"] as? Number)?.toInt()
                ?: defaults.claude.thinkingBudgetTokens
        )

        val geminiMap = SchemaValueCodec.coerceToMap(coerced["gemini"])
        val tokensMap = SchemaValueCodec.coerceToMap(geminiMap["oauthTokens"])
        val access = tokensMap["access_token"]?.toString()?.takeIf { it.isNotBlank() }
        val refresh = tokensMap["refresh_token"]?.toString()?.takeIf { it.isNotBlank() }
        val expiry = (tokensMap["expiry_date"] as? Number)?.toLong()?.takeIf { it > 0L }
        val oauthTokens = if (access != null || refresh != null || expiry != null) {
            GeminiOAuthTokens(accessToken = access, refreshToken = refresh, expiryDate = expiry)
        } else {
            null
        }
        var gemini = GeminiConfig(
            apiKey = geminiMap["apiKey"]?.toString().orEmpty(),
            model = geminiMap["model"]?.toString()?.ifBlank { defaults.gemini.model } ?: defaults.gemini.model,
            oauthTokens = oauthTokens
        )

        val grokMap = SchemaValueCodec.coerceToMap(coerced["grok"])
        var grok = GrokConfig(
            apiKey = grokMap["apiKey"]?.toString().orEmpty(),
            model = grokMap["model"]?.toString()?.ifBlank { defaults.grok.model } ?: defaults.grok.model
        )

        var lmStudioTarget = mapToTarget(
            SchemaValueCodec.coerceToMap(coerced["lmStudioTarget"]),
            AppConfig.DEFAULT_LM_STUDIO_TARGET
        )

        val customOpenAIMap = SchemaValueCodec.coerceToMap(coerced["customOpenAI"])
        val customOpenAI = CustomProviderSelection(
            activeTargetId = customOpenAIMap["activeTargetId"]?.toString().orEmpty()
        )
        var customOpenAITargets = ((coerced["customOpenAITargets"] as? List<*>) ?: emptyList<Any?>())
            .map { mapToTarget(SchemaValueCodec.coerceToMap(it)) }

        val customClaudeMap = SchemaValueCodec.coerceToMap(coerced["customClaude"])
        val customClaude = CustomProviderSelection(
            activeTargetId = customClaudeMap["activeTargetId"]?.toString().orEmpty()
        )
        var customClaudeTargets = ((coerced["customClaudeTargets"] as? List<*>) ?: emptyList<Any?>())
            .map { mapToTarget(SchemaValueCodec.coerceToMap(it)) }

        val customPricing = LinkedHashMap<String, ModelPricing>()
        val rawPricing = coerced["customPricing"]
        if (rawPricing is List<*>) {
            for (item in rawPricing) {
                val m = SchemaValueCodec.coerceToMap(item)
                val modelId = m["model"]?.toString()?.trim().orEmpty()
                if (modelId.isNotEmpty()) {
                    customPricing[modelId] = ModelPricing(
                        inputCostPer1M = (m["inputCostPer1M"] as? Number)?.toDouble() ?: 0.0,
                        outputCostPer1M = (m["outputCostPer1M"] as? Number)?.toDouble() ?: 0.0
                    )
                }
            }
        }

        if (defaultModel.isNotEmpty()) {
            when (activeProvider) {
                "openai" -> if (defaultModel != openai.model) openai = openai.copy(model = defaultModel)
                "claude" -> if (defaultModel != claude.model) claude = claude.copy(model = defaultModel)
                "gemini", "gemini-googleone" -> if (defaultModel != gemini.model) gemini = gemini.copy(model = defaultModel)
                "grok" -> if (defaultModel != grok.model) grok = grok.copy(model = defaultModel)
                "lmstudio" -> if (defaultModel != lmStudioTarget.model) lmStudioTarget = lmStudioTarget.copy(model = defaultModel)
                "custom-openai" -> {
                    val idx = customOpenAITargets.indexOfFirst { it.id == customOpenAI.activeTargetId }
                        .let { if (it >= 0) it else if (customOpenAITargets.isNotEmpty()) 0 else -1 }
                    if (idx >= 0 && customOpenAITargets[idx].model != defaultModel) {
                        customOpenAITargets = customOpenAITargets.toMutableList().apply {
                            this[idx] = this[idx].copy(model = defaultModel)
                        }
                    }
                }
                "custom-claude" -> {
                    val idx = customClaudeTargets.indexOfFirst { it.id == customClaude.activeTargetId }
                        .let { if (it >= 0) it else if (customClaudeTargets.isNotEmpty()) 0 else -1 }
                    if (idx >= 0 && customClaudeTargets[idx].model != defaultModel) {
                        customClaudeTargets = customClaudeTargets.toMutableList().apply {
                            this[idx] = this[idx].copy(model = defaultModel)
                        }
                    }
                }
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
            customPricing = customPricing,
            defaultReasoningLevel = reasoning
        )
    }

    override fun toBinaryValue(instance: AppConfig): BinaryValue = instance.toBinaryValue()

    override fun fromBinaryValue(value: BinaryValue): AppConfig = AppConfig.fromBinaryValue(value)

    override fun toJson(instance: AppConfig): String =
        SchemaJsonCodec.encodeValues(schema, toValueMap(instance), pretty = true)

    override fun fromJson(json: String): AppConfig =
        fromValueMap(SchemaJsonCodec.decodeValues(schema, json))

    private fun defaultModelForProvider(provider: String): String {
        val custom = AiProviderRegistry.getProvider(provider)
        if (custom != null) {
            return custom.defaultModel ?: custom.fallbackModels.firstOrNull()?.id.orEmpty()
        }
        return when (provider) {
            "openai" -> "gpt-4o"
            "claude" -> "claude-3-5-sonnet-20241022"
            "gemini" -> "gemini-2.5-flash"
            "gemini-googleone" -> "gemini-3.6-flash"
            "grok" -> "grok-2"
            "custom-openai" -> "local-model"
            "custom-claude" -> "custom-claude"
            "lmstudio" -> "local-model"
            else -> ""
        }
    }

    private fun resolveActiveModel(instance: AppConfig): String = when (instance.activeProvider) {
        "openai" -> instance.openai.model
        "claude" -> instance.claude.model
        "gemini", "gemini-googleone" -> instance.gemini.model
        "grok" -> instance.grok.model
        "lmstudio" -> instance.lmStudioTarget.model
        "custom-openai" -> {
            (instance.customOpenAITargets.firstOrNull { it.id == instance.customOpenAI.activeTargetId }
                ?: instance.customOpenAITargets.firstOrNull())?.model.orEmpty()
        }
        "custom-claude" -> {
            (instance.customClaudeTargets.firstOrNull { it.id == instance.customClaude.activeTargetId }
                ?: instance.customClaudeTargets.firstOrNull())?.model.orEmpty()
        }
        else -> {
            instance.extra["${instance.activeProvider}Model"]?.asString()
                ?: defaultModelForProvider(instance.activeProvider)
        }
    }

    private fun targetToMap(entry: CustomTargetEntry): LinkedHashMap<String, Any?> = linkedMapOf(
        "id" to entry.id,
        "label" to entry.label,
        "baseUrl" to entry.baseUrl,
        "apiKey" to entry.apiKey,
        "model" to entry.model,
        "contextWindow" to (entry.contextWindow ?: 16384),
        "inputCostPer1M" to (entry.inputCostPer1M ?: 0.0),
        "outputCostPer1M" to (entry.outputCostPer1M ?: 0.0)
    )

    private fun mapToTarget(
        map: Map<String, Any?>,
        fallback: CustomTargetEntry = CustomTargetEntry()
    ): CustomTargetEntry = CustomTargetEntry(
        id = map["id"]?.toString() ?: fallback.id,
        label = map["label"]?.toString() ?: fallback.label,
        baseUrl = map["baseUrl"]?.toString() ?: fallback.baseUrl,
        apiKey = map["apiKey"]?.toString() ?: fallback.apiKey,
        model = map["model"]?.toString() ?: fallback.model,
        contextWindow = (map["contextWindow"] as? Number)?.toInt() ?: fallback.contextWindow,
        inputCostPer1M = (map["inputCostPer1M"] as? Number)?.toDouble() ?: fallback.inputCostPer1M,
        outputCostPer1M = (map["outputCostPer1M"] as? Number)?.toDouble() ?: fallback.outputCostPer1M
    )

    private fun redactNodes(
        nodes: List<SchemaNode>,
        scopeValues: Map<String, Any?>,
        prefix: String,
        secretsOut: MutableMap<String, String>
    ): LinkedHashMap<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in scopeValues) {
            out[k] = v
        }
        for (node in nodes) {
            val path = if (prefix.isEmpty()) node.key else "$prefix.${node.key}"
            when (node) {
                is StringFieldSpec -> {
                    if (node.secret || node.widgetHint == SchemaWidgetHint.SECRET) {
                        val current = scopeValues[node.key]?.toString().orEmpty()
                        secretsOut[path] = current
                        out[node.key] = ""
                    }
                }
                is SchemaGroupSpec -> {
                    val childMap = SchemaValueCodec.coerceToMap(scopeValues[node.key])
                    out[node.key] = redactNodes(node.children, childMap, path, secretsOut)
                }
                is ObjectListFieldSpec -> {
                    val items = SchemaValueCodec.coerceObjectListValue(node, scopeValues[node.key])
                    out[node.key] = items.mapIndexed { idx, itemMap ->
                        redactNodes(node.itemSchema.nodes, itemMap, "$path[$idx]", secretsOut)
                    }
                }
                else -> Unit
            }
        }
        return out
    }

    private suspend fun injectNodes(
        nodes: List<SchemaNode>,
        scopeValues: Map<String, Any?>,
        prefix: String,
        secretLoader: suspend (String) -> String?
    ): LinkedHashMap<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in scopeValues) {
            out[k] = v
        }
        for (node in nodes) {
            val path = if (prefix.isEmpty()) node.key else "$prefix.${node.key}"
            when (node) {
                is StringFieldSpec -> {
                    if (node.secret || node.widgetHint == SchemaWidgetHint.SECRET) {
                        val stored = secretLoader(path)
                        if (!stored.isNullOrBlank()) {
                            out[node.key] = stored
                        }
                    }
                }
                is SchemaGroupSpec -> {
                    val childMap = SchemaValueCodec.coerceToMap(scopeValues[node.key])
                    out[node.key] = injectNodes(node.children, childMap, path, secretLoader)
                }
                is ObjectListFieldSpec -> {
                    val items = SchemaValueCodec.coerceObjectListValue(node, scopeValues[node.key])
                    out[node.key] = items.mapIndexed { idx, itemMap ->
                        injectNodes(node.itemSchema.nodes, itemMap, "$path[$idx]", secretLoader)
                    }
                }
                else -> Unit
            }
        }
        return out
    }
}
