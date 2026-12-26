@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("OpenAiToolSchema")
class JsOpenAiToolSchema(
    val type: String = "function",
    val function: JsOpenAiToolFunction
) {
    fun toPlainObject(): dynamic = JsBinaryValueCodec.fromBinaryValue(toCore().toBinaryValue())
}
