package com.nexustools.knode.codecs.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("BinaryTypeAdapter")
interface JsBinaryTypeAdapter {
    fun toValue(value: dynamic): JsBinaryValue
    fun fromValue(value: JsBinaryValue): dynamic
}
