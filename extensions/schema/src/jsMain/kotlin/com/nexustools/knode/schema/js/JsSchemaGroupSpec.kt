@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaGroupSpec
import com.nexustools.knode.schema.SchemaNode

@JsExport
@JsName("SchemaGroupSpec")
class JsSchemaGroupSpec(
    key: String,
    label: String = "",
    description: String? = null,
    bordered: Boolean = true,
    collapsible: Boolean = false,
    defaultExpanded: Boolean = true,
    children: Array<JsSchemaNode> = emptyArray(),
    sectionId: String? = null,
    fullWidth: Boolean = true,
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null
) : JsSchemaNode() {
    @JsExport.Ignore
    val raw: SchemaGroupSpec = JsSchemaRawSlots.group.consume() ?: SchemaGroupSpec(
        key = key,
        label = label,
        description = description,
        bordered = bordered,
        collapsible = collapsible,
        defaultExpanded = defaultExpanded,
        children = children.map { coerceSchemaNode(it) },
        sectionId = sectionId,
        fullWidth = fullWidth,
        visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
        enabledWhen = coerceSchemaConditionOrNull(enabledWhen)
    )

    @JsExport.Ignore
    override val rawNode: SchemaNode get() = raw

    val bordered: Boolean get() = raw.bordered
    val collapsible: Boolean get() = raw.collapsible
    val defaultExpanded: Boolean get() = raw.defaultExpanded
    val children: Array<JsSchemaNode> get() = raw.children.map { it.toJs() }.toTypedArray()
}
