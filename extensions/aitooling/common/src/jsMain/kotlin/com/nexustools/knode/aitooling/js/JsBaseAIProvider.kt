@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.cost.CostCalculation
import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

private class JsBridgedCoreProvider(
    private val jsOwner: JsBaseAIProvider,
    customPricing: Map<String, ModelPricing>?,
    defaultReasoningMode: AiReasoningMode?
) : BaseAIProvider(customPricing, defaultReasoningMode) {
    override val providerId: String
        get() = jsOwner.providerId

    override val model: String
        get() = jsOwner.model

    override suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val promise = jsOwner.prompt(
            history = history.map { it.toJs() }.toTypedArray(),
            userPrompt = userPrompt,
            options = options?.let {
                JsProviderPromptOptions(
                    reasoningMode = it.reasoningMode?.toJs(),
                    onReasoningToken = it.onReasoningToken
                )
            }
        )
        return JsAiBridge.awaitDynamic(promise).unsafeCast<JsProviderResponse>().toCore()
    }

    override suspend fun promptStream(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions?
    ): ProviderResponse {
        val promise = jsOwner.promptStream(
            history = history.map { it.toJs() }.toTypedArray(),
            userPrompt = userPrompt,
            onToken = onToken,
            options = options?.let {
                JsProviderPromptOptions(
                    reasoningMode = it.reasoningMode?.toJs(),
                    onReasoningToken = it.onReasoningToken
                )
            }
        )
        return JsAiBridge.awaitDynamic(promise).unsafeCast<JsProviderResponse>().toCore()
    }

    fun recordUsageInternal(inputTokens: Int, outputTokens: Int): CostCalculation =
        recordUsage(inputTokens, outputTokens)
}

@JsExport
@JsName("BaseAIProvider")
abstract class JsBaseAIProvider(
    customPricing: dynamic = null,
    defaultReasoningMode: JsAiReasoningMode? = null
) {
    private val bridgedCore: JsBridgedCoreProvider by lazy {
        JsBridgedCoreProvider(
            jsOwner = this,
            customPricing = JsAiBridge.toPricingMap(customPricing),
            defaultReasoningMode = defaultReasoningMode?.toCore()
        )
    }

    @JsExport.Ignore
    internal open val coreDelegate: BaseAIProvider
        get() = bridgedCore

    abstract val providerId: String
    abstract val model: String

    open fun setReasoningMode(mode: JsAiReasoningMode?) {
        coreDelegate.setReasoningMode(mode?.toCore())
    }

    open fun getReasoningMode(): JsAiReasoningMode? =
        coreDelegate.getReasoningMode()?.toJs()

    abstract fun prompt(
        history: Array<JsChatHistoryItem>,
        userPrompt: String,
        options: JsProviderPromptOptions? = null
    ): Promise<JsProviderResponse>

    abstract fun promptStream(
        history: Array<JsChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: JsProviderPromptOptions? = null
    ): Promise<JsProviderResponse>

    protected fun recordUsage(inputTokens: Int, outputTokens: Int): JsCostCalculation =
        bridgedCore.recordUsageInternal(inputTokens, outputTokens).toJs()

    open fun getCostSummary(): JsProviderCostSummary =
        coreDelegate.getCostSummary().toJs()

    open fun getCostPromptContext(): String =
        coreDelegate.getCostPromptContext()
}
