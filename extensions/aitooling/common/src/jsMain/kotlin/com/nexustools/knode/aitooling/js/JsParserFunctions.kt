@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("ParserFunctions")
class JsParserFunctions private constructor() {
    companion object {
        @JsStatic
        fun parsePartialJson(jsonStr: String): dynamic =
            JsBinaryValueCodec.fromBinaryValue(
                com.nexustools.knode.aitooling.parser.parsePartialJson(jsonStr)
            )

        @JsStatic
        fun extractLiveThinkingAndReply(
            rawAccumulatedContent: String,
            explicitReasoningAccumulated: String = ""
        ): JsLiveThinkingAndReply {
            val result = com.nexustools.knode.aitooling.parser.extractLiveThinkingAndReply(
                rawAccumulatedContent,
                explicitReasoningAccumulated
            )
            return JsLiveThinkingAndReply(
                thinkingText = result.thinkingText,
                visibleReplyText = result.visibleReplyText,
                isThinkingOpen = result.isThinkingOpen
            )
        }
    }
}
