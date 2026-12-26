package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.cost.CostCalculation
import com.nexustools.knode.aitooling.cost.CostCalculator

/**
 * Base class for direct completion AI providers supporting cost accumulation,
 * reasoning-level configuration, and streaming/non-streaming prompts.
 */
abstract class BaseAIProvider(
    protected val customPricing: Map<String, ModelPricing>? = null,
    protected var defaultReasoningMode: AiReasoningMode? = null
) {
    abstract val providerId: String
    abstract val model: String

    protected var accumulatedInputTokens: Int = 0
    protected var accumulatedOutputTokens: Int = 0
    protected var accumulatedCostUSD: Double = 0.0

    fun setReasoningMode(mode: AiReasoningMode?) {
        defaultReasoningMode = mode
    }

    fun getReasoningMode(): AiReasoningMode? = defaultReasoningMode

    protected fun getEffectiveReasoning(
        modelSuffix: String? = null,
        options: ProviderPromptOptions? = null
    ): ResolvedReasoningConfig {
        val raw = options?.reasoningMode?.wireValue
            ?: modelSuffix?.takeIf { it.isNotBlank() }
            ?: defaultReasoningMode?.wireValue
        return resolveReasoningConfig(raw)
    }

    abstract suspend fun prompt(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions? = null
    ): ProviderResponse

    abstract suspend fun promptStream(
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: ProviderPromptOptions? = null
    ): ProviderResponse

    protected fun recordUsage(inputTokens: Int, outputTokens: Int): CostCalculation {
        val calc = CostCalculator.calculateCost(model, inputTokens, outputTokens, customPricing)
        accumulatedInputTokens += inputTokens
        accumulatedOutputTokens += outputTokens
        accumulatedCostUSD += calc.totalCostUSD
        return calc
    }

    fun getCostSummary(): ProviderCostSummary = ProviderCostSummary(
        accumulatedInputTokens = accumulatedInputTokens,
        accumulatedOutputTokens = accumulatedOutputTokens,
        accumulatedCostUSD = accumulatedCostUSD
    )

    fun getCostPromptContext(): String = CostCalculator.formatCostPromptContext(
        model = model,
        inputTokens = accumulatedInputTokens,
        outputTokens = accumulatedOutputTokens,
        accumulatedCostUSD = accumulatedCostUSD,
        customPricing = customPricing
    )
}
