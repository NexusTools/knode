@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ProviderCostSummary")
class JsProviderCostSummary(
    val accumulatedInputTokens: Int,
    val accumulatedOutputTokens: Int,
    val accumulatedCostUSD: Double
)
