@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaOption

@JsExport
@JsName("SchemaOption")
class JsSchemaOption(
    value: String,
    label: String = value,
    disabled: Boolean = false,
    group: String? = null,
    metadata: dynamic = null
) {
    @JsExport.Ignore
    val raw: SchemaOption = JsSchemaRawSlots.option.consume() ?: SchemaOption(
        value = value,
        label = label,
        disabled = disabled,
        group = group,
        metadata = jsToKotlinMap(metadata)
    )

    val value: String get() = raw.value
    val label: String get() = raw.label
    val disabled: Boolean get() = raw.disabled
    val group: String? get() = raw.group
    val metadata: dynamic get() = kotlinMapToJs(raw.metadata)
}
