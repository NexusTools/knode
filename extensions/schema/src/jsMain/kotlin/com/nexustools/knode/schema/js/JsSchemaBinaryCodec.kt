@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.codecs.js.JsBinaryValue
import com.nexustools.knode.schema.SchemaBinaryCodec
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaBinaryCodec")
class JsSchemaBinaryCodec private constructor() {
    companion object {
        @JsStatic
        fun toBinaryValue(schema: JsObjectSchema, values: dynamic): JsBinaryValue =
            JsBinaryValue(SchemaBinaryCodec.toBinaryValue(coerceObjectSchema(schema), jsToKotlinMap(values)))

        @JsStatic
        fun fromBinaryValue(schema: JsObjectSchema, value: JsBinaryValue?): dynamic {
            val rawBv = value?.let { v ->
                if ((v as Any?) is JsBinaryValue) (v as JsBinaryValue).raw else null
            }
            return kotlinMapToJs(SchemaBinaryCodec.fromBinaryValue(coerceObjectSchema(schema), rawBv))
        }
    }
}
