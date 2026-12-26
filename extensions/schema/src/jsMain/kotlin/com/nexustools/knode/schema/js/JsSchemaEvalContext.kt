@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaEvalContext

@JsExport
@JsName("SchemaEvalContext")
class JsSchemaEvalContext(
    values: dynamic = null,
    parent: JsSchemaEvalContext? = null,
    index: Int? = null,
    stringValues: dynamic = null
) {
    @JsExport.Ignore
    val raw: SchemaEvalContext = JsSchemaRawSlots.evalContext.consume() ?: SchemaEvalContext(
        values = jsToKotlinMap(values),
        parent = coerceEvalContextOrNull(parent),
        index = index,
        stringValues = jsToKotlinStringMap(stringValues)
    )

    val values: dynamic get() = kotlinMapToJs(raw.values)
    val parent: JsSchemaEvalContext? get() = raw.parent?.let { wrapEvalContext(it) }
    val index: Int? get() = raw.index
    val stringValues: dynamic get() = raw.stringValues?.let { kotlinMapToJs(it) }

    fun child(
        childValues: dynamic,
        index: Int? = null,
        childStringValues: dynamic = null
    ): JsSchemaEvalContext = wrapEvalContext(
        raw.child(
            childValues = jsToKotlinMap(childValues),
            index = index,
            childStringValues = jsToKotlinStringMap(childStringValues)
        )
    )

    fun root(): JsSchemaEvalContext = wrapEvalContext(raw.root())

    fun getValue(path: String): dynamic = kotlinToJs(raw.getValue(path))

    fun getString(path: String, fallback: String = ""): String = raw.getString(path, fallback)

    fun getDouble(path: String): Double? = raw.getDouble(path)

    fun getBoolean(path: String): Boolean? = raw.getBoolean(path)
}
