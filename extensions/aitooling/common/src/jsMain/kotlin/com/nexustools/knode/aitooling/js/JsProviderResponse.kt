@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ProviderResponse")
class JsProviderResponse(
    val text: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val costUSD: Double
)
