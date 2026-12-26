package com.nexustools.knode.codecs.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("BinaryCodec")
interface JsBinaryCodec {
    fun encode(value: dynamic): JsBinaryValue
    fun decode(value: JsBinaryValue): dynamic
}
