@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaFilterValue
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsStatic

@JsExport
@JsName("SchemaFilterValue")
abstract class JsSchemaFilterValue @JsExport.Ignore internal constructor() {
    @JsExport.Ignore
    abstract val raw: SchemaFilterValue

    val value: String?
        get() = (raw as? SchemaFilterValue.Literal)?.value

    val fieldPath: String?
        get() = (raw as? SchemaFilterValue.FieldRef)?.fieldPath

    val required: Boolean?
        get() = (raw as? SchemaFilterValue.FieldRef)?.required

    val fallbackValue: String?
        get() = (raw as? SchemaFilterValue.FieldRef)?.fallbackValue

    @JsExport.Ignore
    private class Impl(
        @JsExport.Ignore
        override val raw: SchemaFilterValue
    ) : JsSchemaFilterValue()

    companion object {
        @JsExport.Ignore
        internal fun wrap(raw: SchemaFilterValue): JsSchemaFilterValue = Impl(raw)

        @JsStatic
        fun literal(value: String): JsSchemaFilterValue =
            Impl(SchemaFilterValue.Literal(value))

        @JsStatic
        fun fieldRef(
            fieldPath: String,
            required: Boolean = true,
            fallbackValue: String? = null
        ): JsSchemaFilterValue = Impl(
            SchemaFilterValue.FieldRef(fieldPath = fieldPath, required = required, fallbackValue = fallbackValue)
        )
    }
}
