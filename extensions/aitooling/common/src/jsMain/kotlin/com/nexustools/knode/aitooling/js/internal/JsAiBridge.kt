@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js.internal

import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ClaudeConfig
import com.nexustools.knode.aitooling.config.CustomProviderSelection
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.config.GrokConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.config.OpenAIConfig
import com.nexustools.knode.aitooling.config.SavedProjectSession
import com.nexustools.knode.aitooling.config.SshSessionConfig
import com.nexustools.knode.aitooling.cost.CostCalculation
import com.nexustools.knode.aitooling.js.JsAiChatMessage
import com.nexustools.knode.aitooling.js.JsAiReasoningLevel
import com.nexustools.knode.aitooling.js.JsAiReasoningMode
import com.nexustools.knode.aitooling.js.JsAiStreamEvent
import com.nexustools.knode.aitooling.js.JsAiStreamRequestPayload
import com.nexustools.knode.aitooling.js.JsAiToolCallDelta
import com.nexustools.knode.aitooling.js.JsAiToolCallDeltaFunction
import com.nexustools.knode.aitooling.js.JsAiToolCallEntry
import com.nexustools.knode.aitooling.js.JsAiToolCallFunction
import com.nexustools.knode.aitooling.js.JsAppConfig
import com.nexustools.knode.aitooling.js.JsChatHistoryItem
import com.nexustools.knode.aitooling.js.JsChatImageAttachment
import com.nexustools.knode.aitooling.js.JsClaudeConfig
import com.nexustools.knode.aitooling.js.JsCostCalculation
import com.nexustools.knode.aitooling.js.JsCustomProviderSelection
import com.nexustools.knode.aitooling.js.JsCustomTargetEntry
import com.nexustools.knode.aitooling.js.JsGeminiConfig
import com.nexustools.knode.aitooling.js.JsGrokConfig
import com.nexustools.knode.aitooling.js.JsModelInfo
import com.nexustools.knode.aitooling.js.JsModelPricing
import com.nexustools.knode.aitooling.js.JsModelThinkingConfig
import com.nexustools.knode.aitooling.js.JsMultiProviderClientConfig
import com.nexustools.knode.aitooling.js.JsOpenAIConfig
import com.nexustools.knode.aitooling.js.JsOpenAiToolFunction
import com.nexustools.knode.aitooling.js.JsOpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.js.JsOpenAiToolSchema
import com.nexustools.knode.aitooling.js.JsProviderCostSummary
import com.nexustools.knode.aitooling.js.JsProviderPromptOptions
import com.nexustools.knode.aitooling.js.JsProviderResponse
import com.nexustools.knode.aitooling.js.JsResolvedReasoningConfig
import com.nexustools.knode.aitooling.js.JsSavedProjectSession
import com.nexustools.knode.aitooling.js.JsSshSessionConfig
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallDelta
import com.nexustools.knode.aitooling.providers.AiToolCallDeltaFunction
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderCostSummary
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.aitooling.providers.ResolvedReasoningConfig
import com.nexustools.knode.aitooling.tools.OpenAiToolFunction
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeAbortError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.await
import kotlinx.coroutines.promise
import kotlin.js.ExperimentalJsExport
import kotlin.js.Promise

internal object JsAiBridge {
    private val promiseScope = CoroutineScope(Dispatchers.Default)

    fun <T> jsPromise(block: suspend () -> T): Promise<T> =
        promiseScope.promise { block() }

    suspend fun awaitDynamic(value: dynamic): dynamic {
        if (value != null && jsTypeOf(value) != "undefined" && jsTypeOf(value.then) == "function") {
            return value.unsafeCast<Promise<dynamic>>().await()
        }
        return value
    }

    fun emptyJsObject(): dynamic = js("({})")

    fun jsObjectKeys(obj: dynamic): Array<String> =
        if (obj == null || jsTypeOf(obj) != "object") emptyArray()
        else js("Object.keys(obj)").unsafeCast<Array<String>>()

    fun toKNodeAbortSignal(signal: dynamic): KNodeAbortSignal? {
        if (signal == null || jsTypeOf(signal) == "undefined") return null
        if (signal is KNodeAbortSignal) return signal as KNodeAbortSignal
        val controller = KNodeAbortController()
        if (signal.aborted == true) {
            controller.abort(toAbortReasonThrowable(signal.reason))
            return controller.signal
        }
        if (jsTypeOf(signal.addEventListener) == "function") {
            val listener: () -> Unit = {
                controller.abort(toAbortReasonThrowable(signal.reason))
            }
            signal.addEventListener("abort", listener, js("({ once: true })"))
        }
        return controller.signal
    }

    fun toJsAbortSignal(signal: KNodeAbortSignal?): dynamic {
        if (signal == null) return null
        val hasAbortController = js("typeof globalThis.AbortController === 'function'") as Boolean
        if (!hasAbortController) return null
        val jsCtrl = js("new globalThis.AbortController()")
        if (signal.aborted) {
            jsCtrl.abort(signal.reason?.message ?: "Aborted")
            return jsCtrl.signal
        }
        signal.addAbortListener { reason ->
            jsCtrl.abort(reason.message ?: "Aborted")
        }
        return jsCtrl.signal
    }

    private fun toAbortReasonThrowable(reason: dynamic): Throwable {
        if (reason is Throwable) return reason as Throwable
        val msg = when {
            reason == null || jsTypeOf(reason) == "undefined" -> "The operation was aborted"
            jsTypeOf(reason) == "string" -> reason as String
            reason.message != null && jsTypeOf(reason.message) == "string" -> reason.message as String
            else -> reason.toString() as String
        }
        return KNodeAbortError(msg)
    }

    fun toBinaryValueMap(raw: dynamic): Map<String, BinaryValue> {
        if (raw == null || jsTypeOf(raw) == "undefined") return emptyMap()
        if (raw is Map<*, *>) {
            val map = raw as Map<*, *>
            val out = LinkedHashMap<String, BinaryValue>(map.size)
            for ((k, v) in map) {
                if (k != null) {
                    out[k.toString()] = JsBinaryValueCodec.toBinaryValue(v)
                }
            }
            return out
        }
        val bv = JsBinaryValueCodec.toBinaryValue(raw)
        return if (bv.isObject || bv.isMap) bv.mapEntries else emptyMap()
    }

    fun fromBinaryValueMap(map: Map<String, BinaryValue>): dynamic =
        JsBinaryValueCodec.fromBinaryValue(BinaryValue.ofObject(map))

    fun toPricingMap(raw: dynamic): Map<String, ModelPricing>? {
        if (raw == null || jsTypeOf(raw) == "undefined") return null
        if (raw is Map<*, *>) {
            val map = raw as Map<*, *>
            val out = LinkedHashMap<String, ModelPricing>(map.size)
            for ((k, v) in map) {
                val key = k?.toString() ?: continue
                out[key] = toModelPricing(v)
            }
            return out
        }
        if (js("raw instanceof Map") as Boolean) {
            val out = LinkedHashMap<String, ModelPricing>()
            raw.forEach { v: dynamic, k: dynamic ->
                if (k != null && jsTypeOf(k) != "undefined") {
                    out[k.toString()] = toModelPricing(v)
                }
            }
            return out
        }
        val keys = jsObjectKeys(raw)
        val out = LinkedHashMap<String, ModelPricing>(keys.size)
        for (k in keys) {
            out[k] = toModelPricing(raw[k])
        }
        return out
    }

    fun toModelPricing(raw: dynamic): ModelPricing {
        if (raw is JsModelPricing) return (raw as JsModelPricing).toCore()
        if (raw is ModelPricing) return raw as ModelPricing
        val inp = (raw?.inputCostPer1M as? Number)?.toDouble() ?: 0.0
        val out = (raw?.outputCostPer1M as? Number)?.toDouble() ?: 0.0
        return ModelPricing(inputCostPer1M = inp, outputCostPer1M = out)
    }

    fun fromPricingMap(map: Map<String, ModelPricing>): dynamic {
        val obj = emptyJsObject()
        for ((k, v) in map) {
            obj[k] = v.toJs()
        }
        return obj
    }

    fun toIntMap(raw: dynamic): Map<String, Int> {
        if (raw == null || jsTypeOf(raw) == "undefined") return emptyMap()
        if (raw is Map<*, *>) {
            val map = raw as Map<*, *>
            val out = LinkedHashMap<String, Int>(map.size)
            for ((k, v) in map) {
                val key = k?.toString() ?: continue
                val num = (v as? Number)?.toInt() ?: continue
                out[key] = num
            }
            return out
        }
        val keys = jsObjectKeys(raw)
        val out = LinkedHashMap<String, Int>(keys.size)
        for (k in keys) {
            val v = raw[k]
            if (v is Number) {
                out[k] = (v as Number).toInt()
            }
        }
        return out
    }

    fun fromIntMap(map: Map<String, Int>): dynamic {
        val obj = emptyJsObject()
        for ((k, v) in map) {
            obj[k] = v
        }
        return obj
    }

    fun toPatchMap(raw: dynamic): Map<String, Any?> {
        if (raw == null || jsTypeOf(raw) == "undefined") return emptyMap()
        val bv = JsBinaryValueCodec.toBinaryValue(raw)
        @Suppress("UNCHECKED_CAST")
        return (bv.toPlainValue() as? Map<String, Any?>) ?: emptyMap()
    }

    fun toModelInfo(raw: dynamic): ModelInfo {
        if (raw is JsModelInfo) return (raw as JsModelInfo).toCore()
        val thinkingRaw = raw.thinking
        val thinking = if (thinkingRaw != null && jsTypeOf(thinkingRaw) != "undefined") {
            if (thinkingRaw is JsModelThinkingConfig) {
                (thinkingRaw as JsModelThinkingConfig).toCore()
            } else {
                val supportedRaw = thinkingRaw.supportedValues
                val supportedList = if (supportedRaw != null && js("Array.isArray(supportedRaw)") as Boolean) {
                    supportedRaw.unsafeCast<Array<String>>().toList()
                } else {
                    emptyList()
                }
                ModelThinkingConfig(
                    parameterName = (thinkingRaw.parameterName as? String).orEmpty(),
                    supportedValues = supportedList,
                    default = thinkingRaw.default as? String
                )
            }
        } else {
            null
        }
        return ModelInfo(
            id = (raw.id as? String).orEmpty(),
            name = (raw.name as? String).orEmpty(),
            contextWindow = (raw.contextWindow as? Number)?.toInt() ?: 32768,
            maxOutputTokens = (raw.maxOutputTokens as? Number)?.toInt(),
            inputCostPer1M = (raw.inputCostPer1M as? Number)?.toDouble() ?: 0.0,
            outputCostPer1M = (raw.outputCostPer1M as? Number)?.toDouble() ?: 0.0,
            cachedInputCostPer1M = (raw.cachedInputCostPer1M as? Number)?.toDouble(),
            thinking = thinking,
            description = raw.description as? String,
            parameters = raw.parameters as? String
        )
    }

    fun toProviderResponse(raw: dynamic): ProviderResponse {
        if (raw is JsProviderResponse) return (raw as JsProviderResponse).toCore()
        return ProviderResponse(
            text = (raw?.text as? String).orEmpty(),
            inputTokens = (raw?.inputTokens as? Number)?.toInt() ?: 0,
            outputTokens = (raw?.outputTokens as? Number)?.toInt() ?: 0,
            costUSD = (raw?.costUSD as? Number)?.toDouble() ?: 0.0
        )
    }

    fun toToolCallDeltaList(toolCallsRaw: dynamic): List<AiToolCallDelta> {
        if (toolCallsRaw == null || jsTypeOf(toolCallsRaw) == "undefined" || !(js("Array.isArray(toolCallsRaw)") as Boolean)) {
            return emptyList()
        }
        val len = toolCallsRaw.length as Int
        return List(len) { idx ->
            val tc = toolCallsRaw[idx]
            if (tc is JsAiToolCallDelta) {
                (tc as JsAiToolCallDelta).toCore()
            } else {
                val fnRaw = tc?.function
                val fn = if (fnRaw != null && jsTypeOf(fnRaw) != "undefined") {
                    if (fnRaw is JsAiToolCallDeltaFunction) {
                        (fnRaw as JsAiToolCallDeltaFunction).toCore()
                    } else {
                        AiToolCallDeltaFunction(
                            name = fnRaw.name as? String,
                            arguments = fnRaw.arguments as? String
                        )
                    }
                } else {
                    null
                }
                AiToolCallDelta(
                    index = (tc?.index as? Number)?.toInt() ?: 0,
                    id = tc?.id as? String,
                    function = fn
                )
            }
        }
    }

    fun toStreamEvent(raw: dynamic): AiStreamEvent {
        if (raw is JsAiStreamEvent) return (raw as JsAiStreamEvent).toCore()
        val type = (raw?.type as? String)?.lowercase().orEmpty()
        return when (type) {
            "done" -> AiStreamEvent.Done
            "error" -> AiStreamEvent.Error((raw?.message as? String).orEmpty())
            else -> AiStreamEvent.Delta(
                content = raw?.content as? String,
                reasoningContent = raw?.reasoningContent as? String,
                toolCalls = toToolCallDeltaList(raw?.toolCalls)
            )
        }
    }
}

internal fun ModelThinkingConfig.toJs(): JsModelThinkingConfig = JsModelThinkingConfig(
    parameterName = parameterName,
    supportedValues = supportedValues.toTypedArray(),
    default = default
)

internal fun JsModelThinkingConfig.toCore(): ModelThinkingConfig = ModelThinkingConfig(
    parameterName = parameterName,
    supportedValues = supportedValues.toList(),
    default = default
)

internal fun ModelInfo.toJs(): JsModelInfo = JsModelInfo(
    id = id,
    name = name,
    contextWindow = contextWindow,
    maxOutputTokens = maxOutputTokens,
    inputCostPer1M = inputCostPer1M,
    outputCostPer1M = outputCostPer1M,
    cachedInputCostPer1M = cachedInputCostPer1M,
    thinking = thinking?.toJs(),
    description = description,
    parameters = parameters
)

internal fun JsModelInfo.toCore(): ModelInfo = ModelInfo(
    id = id,
    name = name,
    contextWindow = contextWindow,
    maxOutputTokens = maxOutputTokens,
    inputCostPer1M = inputCostPer1M,
    outputCostPer1M = outputCostPer1M,
    cachedInputCostPer1M = cachedInputCostPer1M,
    thinking = thinking?.toCore(),
    description = description,
    parameters = parameters
)

internal fun ModelPricing.toJs(): JsModelPricing = JsModelPricing(
    inputCostPer1M = inputCostPer1M,
    outputCostPer1M = outputCostPer1M
)

internal fun JsModelPricing.toCore(): ModelPricing = ModelPricing(
    inputCostPer1M = inputCostPer1M,
    outputCostPer1M = outputCostPer1M
)

internal fun OpenAIConfig.toJs(): JsOpenAIConfig = JsOpenAIConfig(
    apiKey = apiKey,
    model = model,
    thinkingBudgetTokens = thinkingBudgetTokens
)

internal fun JsOpenAIConfig.toCore(): OpenAIConfig = OpenAIConfig(
    apiKey = apiKey,
    model = model,
    thinkingBudgetTokens = thinkingBudgetTokens
)

internal fun ClaudeConfig.toJs(): JsClaudeConfig = JsClaudeConfig(
    apiKey = apiKey,
    model = model,
    thinkingBudgetTokens = thinkingBudgetTokens
)

internal fun JsClaudeConfig.toCore(): ClaudeConfig = ClaudeConfig(
    apiKey = apiKey,
    model = model,
    thinkingBudgetTokens = thinkingBudgetTokens
)

internal fun GeminiConfig.toJs(): JsGeminiConfig = JsGeminiConfig(
    apiKey = apiKey,
    model = model
)

internal fun JsGeminiConfig.toCore(): GeminiConfig = GeminiConfig(
    apiKey = apiKey,
    model = model
)

internal fun GrokConfig.toJs(): JsGrokConfig = JsGrokConfig(
    apiKey = apiKey,
    model = model
)

internal fun JsGrokConfig.toCore(): GrokConfig = GrokConfig(
    apiKey = apiKey,
    model = model
)

internal fun CustomProviderSelection.toJs(): JsCustomProviderSelection =
    JsCustomProviderSelection(activeTargetId = activeTargetId)

internal fun JsCustomProviderSelection.toCore(): CustomProviderSelection =
    CustomProviderSelection(activeTargetId = activeTargetId)

internal fun CustomTargetEntry.toJs(): JsCustomTargetEntry = JsCustomTargetEntry(
    id = id,
    label = label,
    baseUrl = baseUrl,
    apiKey = apiKey,
    model = model,
    contextWindow = contextWindow,
    inputCostPer1M = inputCostPer1M,
    outputCostPer1M = outputCostPer1M
)

internal fun JsCustomTargetEntry.toCore(): CustomTargetEntry = CustomTargetEntry(
    id = id,
    label = label,
    baseUrl = baseUrl,
    apiKey = apiKey,
    model = model,
    contextWindow = contextWindow,
    inputCostPer1M = inputCostPer1M,
    outputCostPer1M = outputCostPer1M
)

internal fun SshSessionConfig.toJs(): JsSshSessionConfig = JsSshSessionConfig(
    host = host,
    port = port,
    username = username,
    auth = auth,
    remotePath = remotePath
)

internal fun JsSshSessionConfig.toCore(): SshSessionConfig = SshSessionConfig(
    host = host,
    port = port,
    username = username,
    auth = auth,
    remotePath = remotePath
)

internal fun SavedProjectSession.toJs(): JsSavedProjectSession = JsSavedProjectSession(
    id = id,
    title = title,
    folderPath = folderPath,
    isSSH = isSSH,
    sshConfig = sshConfig?.toJs()
)

internal fun JsSavedProjectSession.toCore(): SavedProjectSession = SavedProjectSession(
    id = id,
    title = title,
    folderPath = folderPath,
    isSSH = isSSH,
    sshConfig = sshConfig?.toCore()
)

internal fun AiReasoningLevel.toJs(): JsAiReasoningLevel = when (this) {
    AiReasoningLevel.LOW -> JsAiReasoningLevel.LOW
    AiReasoningLevel.MEDIUM -> JsAiReasoningLevel.MEDIUM
    AiReasoningLevel.MAX -> JsAiReasoningLevel.MAX
}

internal fun JsAiReasoningLevel.toCore(): AiReasoningLevel = when (this) {
    JsAiReasoningLevel.LOW -> AiReasoningLevel.LOW
    JsAiReasoningLevel.MEDIUM -> AiReasoningLevel.MEDIUM
    JsAiReasoningLevel.MAX -> AiReasoningLevel.MAX
}

internal fun AiReasoningMode.toJs(): JsAiReasoningMode = when (this) {
    AiReasoningMode.NONE -> JsAiReasoningMode.NONE
    AiReasoningMode.LOW -> JsAiReasoningMode.LOW
    AiReasoningMode.MEDIUM -> JsAiReasoningMode.MEDIUM
    AiReasoningMode.MAX -> JsAiReasoningMode.MAX
}

internal fun JsAiReasoningMode.toCore(): AiReasoningMode = when (this) {
    JsAiReasoningMode.NONE -> AiReasoningMode.NONE
    JsAiReasoningMode.LOW -> AiReasoningMode.LOW
    JsAiReasoningMode.MEDIUM -> AiReasoningMode.MEDIUM
    JsAiReasoningMode.MAX -> AiReasoningMode.MAX
}

internal fun AppConfig.toJs(): JsAppConfig = JsAppConfig(
    activeProvider = activeProvider,
    openai = openai.toJs(),
    claude = claude.toJs(),
    gemini = gemini.toJs(),
    grok = grok.toJs(),
    customOpenAI = customOpenAI.toJs(),
    customClaude = customClaude.toJs(),
    customOpenAITargets = customOpenAITargets.map { it.toJs() }.toTypedArray(),
    customClaudeTargets = customClaudeTargets.map { it.toJs() }.toTypedArray(),
    lmStudioTarget = lmStudioTarget.toJs(),
    lmStudioModelContextSizes = JsAiBridge.fromIntMap(lmStudioModelContextSizes),
    customPricing = JsAiBridge.fromPricingMap(customPricing),
    openProjects = openProjects.map { it.toJs() }.toTypedArray(),
    defaultReasoningLevel = defaultReasoningLevel.toJs(),
    extra = JsAiBridge.fromBinaryValueMap(extra)
)

internal fun JsAppConfig.toCore(): AppConfig = AppConfig(
    activeProvider = activeProvider,
    openai = openai.toCore(),
    claude = claude.toCore(),
    gemini = gemini.toCore(),
    grok = grok.toCore(),
    customOpenAI = customOpenAI.toCore(),
    customClaude = customClaude.toCore(),
    customOpenAITargets = customOpenAITargets.map { it.toCore() },
    customClaudeTargets = customClaudeTargets.map { it.toCore() },
    lmStudioTarget = lmStudioTarget.toCore(),
    lmStudioModelContextSizes = JsAiBridge.toIntMap(lmStudioModelContextSizes),
    customPricing = JsAiBridge.toPricingMap(customPricing) ?: emptyMap(),
    openProjects = openProjects.map { it.toCore() },
    defaultReasoningLevel = defaultReasoningLevel.toCore(),
    extra = JsAiBridge.toBinaryValueMap(extra)
)

internal fun CostCalculation.toJs(): JsCostCalculation = JsCostCalculation(
    model = model,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    inputCostUSD = inputCostUSD,
    outputCostUSD = outputCostUSD,
    totalCostUSD = totalCostUSD
)

internal fun ChatImageAttachment.toJs(): JsChatImageAttachment = JsChatImageAttachment(
    mimeType = mimeType,
    base64Data = base64Data,
    label = label
)

internal fun JsChatImageAttachment.toCore(): ChatImageAttachment = ChatImageAttachment(
    mimeType = mimeType,
    base64Data = base64Data,
    label = label
)

internal fun ChatHistoryItem.toJs(): JsChatHistoryItem = JsChatHistoryItem(
    type = type,
    text = text,
    images = images.map { it.toJs() }.toTypedArray()
)

internal fun JsChatHistoryItem.toCore(): ChatHistoryItem = ChatHistoryItem(
    type = type,
    text = text,
    images = images.map { it.toCore() }
)

internal fun ProviderResponse.toJs(): JsProviderResponse = JsProviderResponse(
    text = text,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    costUSD = costUSD
)

internal fun JsProviderResponse.toCore(): ProviderResponse = ProviderResponse(
    text = text,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    costUSD = costUSD
)

internal fun ProviderCostSummary.toJs(): JsProviderCostSummary = JsProviderCostSummary(
    accumulatedInputTokens = accumulatedInputTokens,
    accumulatedOutputTokens = accumulatedOutputTokens,
    accumulatedCostUSD = accumulatedCostUSD
)

internal fun JsProviderPromptOptions.toCore(): ProviderPromptOptions = ProviderPromptOptions(
    reasoningMode = reasoningMode?.toCore(),
    onReasoningToken = onReasoningToken
)

internal fun ResolvedReasoningConfig.toJs(): JsResolvedReasoningConfig = JsResolvedReasoningConfig(
    mode = mode.toJs(),
    openaiEffort = openaiEffort,
    claudeThinkingType = claudeThinkingType,
    claudeBudgetTokens = claudeBudgetTokens,
    geminiThinkingLevel = geminiThinkingLevel,
    geminiThinkingBudget = geminiThinkingBudget,
    maxReasoningTokens = maxReasoningTokens
)

internal fun AiToolCallFunction.toJs(): JsAiToolCallFunction = JsAiToolCallFunction(
    name = name,
    arguments = arguments
)

internal fun JsAiToolCallFunction.toCore(): AiToolCallFunction = AiToolCallFunction(
    name = name,
    arguments = arguments
)

internal fun AiToolCallEntry.toJs(): JsAiToolCallEntry = JsAiToolCallEntry(
    id = id,
    type = type,
    function = function.toJs()
)

internal fun JsAiToolCallEntry.toCore(): AiToolCallEntry = AiToolCallEntry(
    id = id,
    type = type,
    function = function.toCore()
)

internal fun AiToolCallDeltaFunction.toJs(): JsAiToolCallDeltaFunction = JsAiToolCallDeltaFunction(
    name = name,
    arguments = arguments
)

internal fun JsAiToolCallDeltaFunction.toCore(): AiToolCallDeltaFunction = AiToolCallDeltaFunction(
    name = name,
    arguments = arguments
)

internal fun AiToolCallDelta.toJs(): JsAiToolCallDelta = JsAiToolCallDelta(
    index = index,
    id = id,
    function = function?.toJs()
)

internal fun JsAiToolCallDelta.toCore(): AiToolCallDelta = AiToolCallDelta(
    index = index,
    id = id,
    function = function?.toCore()
)

internal fun AiChatMessage.toJs(): JsAiChatMessage = JsAiChatMessage(
    role = role,
    content = content,
    name = name,
    toolCallId = toolCallId,
    toolCalls = toolCalls?.map { it.toJs() }?.toTypedArray()
)

internal fun JsAiChatMessage.toCore(): AiChatMessage = AiChatMessage(
    role = role,
    content = content,
    name = name,
    toolCallId = toolCallId,
    toolCalls = toolCalls?.map { it.toCore() }
)

internal fun AiStreamEvent.toJs(): JsAiStreamEvent = when (this) {
    is AiStreamEvent.Delta -> JsAiStreamEvent.Delta(
        content = content,
        reasoningContent = reasoningContent,
        toolCalls = toolCalls.map { it.toJs() }.toTypedArray()
    )
    is AiStreamEvent.Done -> JsAiStreamEvent.Done
    is AiStreamEvent.Error -> JsAiStreamEvent.Error(message = message)
}

internal fun JsAiStreamEvent.toCore(): AiStreamEvent = when (this) {
    is JsAiStreamEvent.Delta -> AiStreamEvent.Delta(
        content = content,
        reasoningContent = reasoningContent,
        toolCalls = JsAiBridge.toToolCallDeltaList(toolCalls)
    )
    is JsAiStreamEvent.Done -> AiStreamEvent.Done
    is JsAiStreamEvent.Error -> AiStreamEvent.Error(message = message)
}

internal fun OpenAiToolFunctionParameters.toJs(): JsOpenAiToolFunctionParameters = JsOpenAiToolFunctionParameters(
    type = type,
    properties = JsAiBridge.fromBinaryValueMap(properties),
    required = required?.toTypedArray()
)

internal fun JsOpenAiToolFunctionParameters.toCore(): OpenAiToolFunctionParameters = OpenAiToolFunctionParameters(
    type = type,
    properties = JsAiBridge.toBinaryValueMap(properties),
    required = required?.toList()
)

internal fun OpenAiToolFunction.toJs(): JsOpenAiToolFunction = JsOpenAiToolFunction(
    name = name,
    description = description,
    parameters = parameters.toJs()
)

internal fun JsOpenAiToolFunction.toCore(): OpenAiToolFunction = OpenAiToolFunction(
    name = name,
    description = description,
    parameters = parameters.toCore()
)

internal fun OpenAiToolSchema.toJs(): JsOpenAiToolSchema = JsOpenAiToolSchema(
    type = type,
    function = function.toJs()
)

internal fun JsOpenAiToolSchema.toCore(): OpenAiToolSchema = OpenAiToolSchema(
    type = type,
    function = function.toCore()
)

internal fun AiStreamRequestPayload.toJs(): JsAiStreamRequestPayload = JsAiStreamRequestPayload(
    provider = provider,
    model = model,
    messages = messages.map { it.toJs() }.toTypedArray(),
    tools = tools.map { it.toJs() }.toTypedArray(),
    toolChoice = toolChoice,
    stream = stream,
    temperature = temperature,
    reasoningEffort = reasoningEffort,
    reasoningLevel = reasoningLevel?.toJs(),
    maxReasoningTokens = maxReasoningTokens
)

internal fun JsAiStreamRequestPayload.toCore(): AiStreamRequestPayload = AiStreamRequestPayload(
    provider = provider,
    model = model,
    messages = messages.map { it.toCore() },
    tools = tools.map { it.toCore() },
    toolChoice = toolChoice,
    stream = stream,
    temperature = temperature,
    reasoningEffort = reasoningEffort,
    reasoningLevel = reasoningLevel?.toCore(),
    maxReasoningTokens = maxReasoningTokens
)

internal fun MultiProviderClientConfig.toJs(): JsMultiProviderClientConfig = JsMultiProviderClientConfig(
    activeProvider = activeProvider,
    lmStudioUrl = lmStudioUrl,
    aiModel = aiModel,
    openaiApiKey = openaiApiKey,
    openaiModel = openaiModel,
    claudeApiKey = claudeApiKey,
    claudeModel = claudeModel,
    geminiApiKey = geminiApiKey,
    geminiModel = geminiModel,
    grokApiKey = grokApiKey,
    grokModel = grokModel,
    customOpenAiBaseUrl = customOpenAiBaseUrl,
    customOpenAiApiKey = customOpenAiApiKey,
    customOpenAiModel = customOpenAiModel,
    customClaudeBaseUrl = customClaudeBaseUrl,
    customClaudeApiKey = customClaudeApiKey,
    customClaudeModel = customClaudeModel,
    extra = JsAiBridge.fromBinaryValueMap(extra)
)

internal fun JsMultiProviderClientConfig.toCore(): MultiProviderClientConfig = MultiProviderClientConfig(
    activeProvider = activeProvider,
    lmStudioUrl = lmStudioUrl,
    aiModel = aiModel,
    openaiApiKey = openaiApiKey,
    openaiModel = openaiModel,
    claudeApiKey = claudeApiKey,
    claudeModel = claudeModel,
    geminiApiKey = geminiApiKey,
    geminiModel = geminiModel,
    grokApiKey = grokApiKey,
    grokModel = grokModel,
    customOpenAiBaseUrl = customOpenAiBaseUrl,
    customOpenAiApiKey = customOpenAiApiKey,
    customOpenAiModel = customOpenAiModel,
    customClaudeBaseUrl = customClaudeBaseUrl,
    customClaudeApiKey = customClaudeApiKey,
    customClaudeModel = customClaudeModel,
    extra = JsAiBridge.toBinaryValueMap(extra)
)
