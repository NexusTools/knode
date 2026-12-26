@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge.emptyJsObject
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("OpenAiToolFunctionParameters")
class JsOpenAiToolFunctionParameters(
    val type: String = "object",
    val properties: dynamic = emptyJsObject(),
    val required: Array<String>? = null
) {
    fun toPlainObject(): dynamic = JsBinaryValueCodec.fromBinaryValue(toCore().toBinaryValue())
}
