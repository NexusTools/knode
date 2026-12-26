@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("LiveThinkingAndReply")
class JsLiveThinkingAndReply(
    val thinkingText: String,
    val visibleReplyText: String,
    val isThinkingOpen: Boolean
)
