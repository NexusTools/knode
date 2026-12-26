@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaLabelUtil
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaLabelUtil")
class JsSchemaLabelUtil private constructor() {
    companion object {
        @JsStatic
        fun formatKeyAsLabel(rawKey: String): String =
            SchemaLabelUtil.formatKeyAsLabel(rawKey)

        @JsStatic
        fun resolveNodeLabel(node: JsSchemaNode, translator: ((String) -> String)? = null): String =
            SchemaLabelUtil.resolveNodeLabel(coerceSchemaNode(node), translator)

        @JsStatic
        fun resolveLabel(label: String, key: String, translator: ((String) -> String)? = null): String =
            SchemaLabelUtil.resolveLabel(label, key, translator)
    }
}
