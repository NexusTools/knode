@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaSectionSpec

@JsExport
@JsName("SchemaSectionSpec")
class JsSchemaSectionSpec(
    id: String,
    title: String = id,
    description: String? = null,
    icon: String? = null
) {
    @JsExport.Ignore
    val raw: SchemaSectionSpec = JsSchemaRawSlots.section.consume()
        ?: SchemaSectionSpec(id = id, title = title, description = description, icon = icon)

    val id: String get() = raw.id
    val title: String get() = raw.title
    val description: String? get() = raw.description
    val icon: String? get() = raw.icon
}
