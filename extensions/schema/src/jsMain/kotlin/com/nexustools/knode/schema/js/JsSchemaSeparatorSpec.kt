@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaNode
import com.nexustools.knode.schema.SchemaSeparatorSpec

@JsExport
@JsName("SchemaSeparatorSpec")
class JsSchemaSeparatorSpec(
    key: String,
    label: String = "",
    description: String? = null,
    showLine: Boolean = true,
    sectionId: String? = null,
    fullWidth: Boolean = true,
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null
) : JsSchemaNode() {
    @JsExport.Ignore
    val raw: SchemaSeparatorSpec = JsSchemaRawSlots.separator.consume() ?: SchemaSeparatorSpec(
        key = key,
        label = label,
        description = description,
        showLine = showLine,
        sectionId = sectionId,
        fullWidth = fullWidth,
        visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
        enabledWhen = coerceSchemaConditionOrNull(enabledWhen)
    )

    @JsExport.Ignore
    override val rawNode: SchemaNode get() = raw

    val showLine: Boolean get() = raw.showLine
}
