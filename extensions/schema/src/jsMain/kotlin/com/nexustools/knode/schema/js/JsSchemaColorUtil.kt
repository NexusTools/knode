@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaColorUtil
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaColorUtil")
class JsSchemaColorUtil private constructor() {
    companion object {
        @JsStatic
        fun toHex(r: Int, g: Int, b: Int, a: Int = 255, includeAlpha: Boolean = a < 255): String =
            SchemaColorUtil.toHex(r = r, g = g, b = b, a = a, includeAlpha = includeAlpha)

        @JsStatic
        fun parseCssOrHex(raw: String): Array<Int>? =
            SchemaColorUtil.parseCssOrHex(raw)?.toTypedArray()

        @JsStatic
        fun parseCssOrHexOrDefault(raw: String): Array<Int> =
            SchemaColorUtil.parseCssOrHexOrDefault(raw).toTypedArray()
    }
}
