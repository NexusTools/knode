@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaAsyncGroupSpec
import com.nexustools.knode.schema.SchemaNode

@JsExport
@JsName("SchemaAsyncGroupSpec")
class JsSchemaAsyncGroupSpec(
    key: String,
    label: String = "",
    description: String? = null,
    bordered: Boolean = true,
    collapsible: Boolean = false,
    defaultExpanded: Boolean = true,
    loadingText: String = "Loading...",
    loader: () -> JsSchemaAsyncResult = { JsSchemaAsyncResult.resolved(emptyArray<JsSchemaNode>()) },
    sectionId: String? = null,
    fullWidth: Boolean = true,
    visibleWhen: JsSchemaCondition? = null,
    enabledWhen: JsSchemaCondition? = null
) : JsSchemaNode() {
    @JsExport.Ignore
    val raw: SchemaAsyncGroupSpec = JsSchemaRawSlots.asyncGroup.consume() ?: SchemaAsyncGroupSpec(
        key = key,
        label = label,
        description = description,
        bordered = bordered,
        collapsible = collapsible,
        defaultExpanded = defaultExpanded,
        loadingText = loadingText,
        loader = {
            coerceAsyncResult(loader()).map { resolved -> coerceSchemaNodesFromAny(resolved) }
        },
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
    val loadingText: String get() = raw.loadingText

    fun load(): JsSchemaAsyncResult =
        JsSchemaAsyncResult(raw.loader().map { nodes -> nodes })
}
