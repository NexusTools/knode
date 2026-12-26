@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaIndexedGroupSpec
import com.nexustools.knode.schema.SchemaNode

@JsExport
@JsName("SchemaIndexedGroupSpec")
class JsSchemaIndexedGroupSpec(
    key: String,
    label: String = "",
    description: String? = null,
    count: Int = 20,
    indexLabelPrefix: String = "Level",
    children: Array<JsSchemaNode> = emptyArray(),
    serializeAsJsonString: Boolean = false,
    bordered: Boolean = true,
    sectionId: String? = null,
    fullWidth: Boolean = true,
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null
) : JsSchemaNode() {
    @JsExport.Ignore
    val raw: SchemaIndexedGroupSpec = JsSchemaRawSlots.indexedGroup.consume() ?: SchemaIndexedGroupSpec(
        key = key,
        label = label,
        description = description,
        count = count,
        indexLabelPrefix = indexLabelPrefix,
        children = children.map { coerceSchemaNode(it) },
        serializeAsJsonString = serializeAsJsonString,
        bordered = bordered,
        sectionId = sectionId,
        fullWidth = fullWidth,
        visibleWhen = coerceSchemaConditionOrNull(visibleWhen),
        enabledWhen = coerceSchemaConditionOrNull(enabledWhen)
    )

    @JsExport.Ignore
    override val rawNode: SchemaNode get() = raw

    val count: Int get() = raw.count
    val indexLabelPrefix: String get() = raw.indexLabelPrefix
    val children: Array<JsSchemaNode> get() = raw.children.map { it.toJs() }.toTypedArray()
    val serializeAsJsonString: Boolean get() = raw.serializeAsJsonString
    val bordered: Boolean get() = raw.bordered
}
