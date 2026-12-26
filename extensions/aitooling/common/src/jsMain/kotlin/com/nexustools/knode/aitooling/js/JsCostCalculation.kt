@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("CostCalculation")
class JsCostCalculation(
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val inputCostUSD: Double,
    val outputCostUSD: Double,
    val totalCostUSD: Double
)
