@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaRowVariantSpec

@JsExport
@JsName("SchemaRowVariantSpec")
class JsSchemaRowVariantSpec(
    id: String,
    label: String = id,
    slotFields: Array<JsSchemaFieldSpec> = emptyArray()
) {
    @JsExport.Ignore
    val raw: SchemaRowVariantSpec = JsSchemaRawSlots.rowVariant.consume() ?: SchemaRowVariantSpec(
        id = id,
        label = label,
        slotFields = slotFields.map { coerceSchemaFieldSpec(it) }
    )

    val id: String get() = raw.id
    val label: String get() = raw.label
    val slotFields: Array<JsSchemaFieldSpec> get() = raw.slotFields.map { it.toJsField() }.toTypedArray()
}
