@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("OpenAiToolFunction")
class JsOpenAiToolFunction(
    val name: String,
    val description: String,
    val parameters: JsOpenAiToolFunctionParameters = JsOpenAiToolFunctionParameters()
) {
    fun toPlainObject(): dynamic = JsBinaryValueCodec.fromBinaryValue(toCore().toBinaryValue())
}
