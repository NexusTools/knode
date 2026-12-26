@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ModelThinkingConfig")
class JsModelThinkingConfig(
    val parameterName: String,
    val supportedValues: Array<String>,
    val default: String? = null
)
