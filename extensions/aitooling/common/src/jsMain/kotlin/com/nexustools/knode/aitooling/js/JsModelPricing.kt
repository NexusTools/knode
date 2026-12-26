@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ModelPricing")
class JsModelPricing(
    val inputCostPer1M: Double = 0.0,
    val outputCostPer1M: Double = 0.0
)
