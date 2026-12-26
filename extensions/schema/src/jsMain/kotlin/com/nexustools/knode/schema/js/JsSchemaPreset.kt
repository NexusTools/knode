@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaPreset

@JsExport
@JsName("SchemaPreset")
class JsSchemaPreset(
    id: String,
    label: String = id,
    description: String? = null,
    values: dynamic = null
) {
    @JsExport.Ignore
    val raw: SchemaPreset = JsSchemaRawSlots.preset.consume() ?: SchemaPreset(
        id = id,
        label = label,
        description = description,
        values = jsToKotlinMap(values)
    )

    val id: String get() = raw.id
    val label: String get() = raw.label
    val description: String? get() = raw.description
    val values: dynamic get() = kotlinMapToJs(raw.values)
}
