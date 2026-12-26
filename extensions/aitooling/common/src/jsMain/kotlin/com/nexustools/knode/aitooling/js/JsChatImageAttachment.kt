@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ChatImageAttachment")
class JsChatImageAttachment(
    val mimeType: String,
    val base64Data: String,
    val label: String? = null
)
