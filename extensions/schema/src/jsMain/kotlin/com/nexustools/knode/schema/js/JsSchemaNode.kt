@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaNode

@JsExport
@JsName("SchemaNode")
abstract class JsSchemaNode @JsExport.Ignore internal constructor() {
    @JsExport.Ignore
    abstract val rawNode: SchemaNode

    val key: String get() = rawNode.key
    val label: String get() = rawNode.label
    val description: String? get() = rawNode.description
    val sectionId: String? get() = rawNode.sectionId
    val fullWidth: Boolean get() = rawNode.fullWidth
    val visibleWhen: JsSchemaCondition? get() = rawNode.visibleWhen?.toJs()
    val enabledWhen: JsSchemaCondition? get() = rawNode.enabledWhen?.toJs()
}
