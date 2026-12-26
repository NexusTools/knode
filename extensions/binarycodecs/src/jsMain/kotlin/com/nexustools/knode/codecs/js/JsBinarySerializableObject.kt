package com.nexustools.knode.codecs.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("BinarySerializableObject")
interface JsBinarySerializableObject {
    fun toBinaryMap(): dynamic
    fun fromBinaryFields(fields: dynamic): dynamic
}
