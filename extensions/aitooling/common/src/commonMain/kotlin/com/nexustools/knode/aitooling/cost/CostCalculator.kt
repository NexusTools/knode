package com.nexustools.knode.aitooling.cost

import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Calculates token costs and formats system-prompt cost context blocks.
 */
object CostCalculator {
    private val pricingLock = KNodePlatformLock()
    private val registeredPricing = LinkedHashMap<String, ModelPricing>()

    fun registerPricing(entries: Map<String, ModelPricing>) {
        if (entries.isEmpty()) return
        pricingLock.withLock {
            registeredPricing.putAll(entries)
        }
    }

    fun registerModelsPricing(models: List<ModelInfo>) {
        if (models.isEmpty()) return
        pricingLock.withLock {
            for (model in models) {
                if (model.inputCostPer1M > 0.0 || model.outputCostPer1M > 0.0) {
                    registeredPricing[model.id] = ModelPricing(
                        inputCostPer1M = model.inputCostPer1M,
                        outputCostPer1M = model.outputCostPer1M
                    )
                }
            }
        }
    }

    fun clearRegisteredPricing() {
        pricingLock.withLock {
            registeredPricing.clear()
        }
    }

    fun getModelPricing(
        model: String,
        customPricing: Map<String, ModelPricing>? = null
    ): ModelPricing {
        val baseModel = model.substringBefore(":")
        customPricing?.get(baseModel)?.let { return it }
        pricingLock.withLock { registeredPricing[baseModel] }?.let { return it }
        defaultPricingTable[baseModel]?.let { return it }
        return ModelPricing(inputCostPer1M = 0.0, outputCostPer1M = 0.0)
    }

    fun calculateCost(
        model: String,
        inputTokens: Int,
        outputTokens: Int,
        customPricing: Map<String, ModelPricing>? = null
    ): CostCalculation {
        val pricing = getModelPricing(model, customPricing)
        val inputCostUSD = (inputTokens.toDouble() / 1_000_000.0) * pricing.inputCostPer1M
        val outputCostUSD = (outputTokens.toDouble() / 1_000_000.0) * pricing.outputCostPer1M
        val totalCostUSD = inputCostUSD + outputCostUSD

        return CostCalculation(
            model = model,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            inputCostUSD = inputCostUSD,
            outputCostUSD = outputCostUSD,
            totalCostUSD = totalCostUSD
        )
    }

    fun formatCostPromptContext(
        model: String,
        inputTokens: Int,
        outputTokens: Int,
        accumulatedCostUSD: Double,
        customPricing: Map<String, ModelPricing>? = null
    ): String {
        val pricing = getModelPricing(model, customPricing)
        return listOf(
            "[SYSTEM COST CONTEXT]",
            "Model: $model",
            "Pricing: $${formatFixed(pricing.inputCostPer1M, 2)}/1M input tokens, $${formatFixed(pricing.outputCostPer1M, 2)}/1M output tokens",
            "Session Consumption: $inputTokens input tokens, $outputTokens output tokens",
            "Total Spent USD: $${formatFixed(accumulatedCostUSD, 6)}"
        ).joinToString("\n")
    }

    private fun formatFixed(value: Double, decimals: Int): String {
        val scale = 10.0.pow(decimals)
        val scaled = (value * scale).roundToLong()
        val sign = if (scaled < 0L) "-" else ""
        val absVal = abs(scaled)
        val intPart = absVal / scale.toLong()
        val fracPart = (absVal % scale.toLong()).toString().padStart(decimals, '0')
        return "$sign$intPart.$fracPart"
    }
}
