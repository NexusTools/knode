@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("ChatHistoryItem")
class JsChatHistoryItem(
    val type: String,
    val text: String,
    val images: Array<JsChatImageAttachment> = emptyArray()
)
