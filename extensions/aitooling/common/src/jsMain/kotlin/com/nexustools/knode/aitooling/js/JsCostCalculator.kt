@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.toJs
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("CostCalculator")
class JsCostCalculator private constructor() {
    companion object {
        @JsStatic
        fun getModelPricing(
            model: String,
            customPricing: dynamic = null
        ): JsModelPricing = CostCalculator.getModelPricing(
            model = model,
            customPricing = JsAiBridge.toPricingMap(customPricing)
        ).toJs()

        @JsStatic
        fun calculateCost(
            model: String,
            inputTokens: Int,
            outputTokens: Int,
            customPricing: dynamic = null
        ): JsCostCalculation = CostCalculator.calculateCost(
            model = model,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            customPricing = JsAiBridge.toPricingMap(customPricing)
        ).toJs()

        @JsStatic
        fun formatCostPromptContext(
            model: String,
            inputTokens: Int,
            outputTokens: Int,
            accumulatedCostUSD: Double,
            customPricing: dynamic = null
        ): String = CostCalculator.formatCostPromptContext(
            model = model,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            accumulatedCostUSD = accumulatedCostUSD,
            customPricing = JsAiBridge.toPricingMap(customPricing)
        )
    }
}
