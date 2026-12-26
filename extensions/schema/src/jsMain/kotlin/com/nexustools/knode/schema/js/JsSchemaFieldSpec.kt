@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaFieldSpec
import com.nexustools.knode.schema.SchemaNode

@JsExport
@JsName("SchemaFieldSpec")
abstract class JsSchemaFieldSpec @JsExport.Ignore internal constructor() : JsSchemaNode() {
    @JsExport.Ignore
    abstract val rawFieldSpec: SchemaFieldSpec

    @JsExport.Ignore
    override val rawNode: SchemaNode get() = rawFieldSpec

    open val defaultValue: dynamic get() = kotlinToJs(rawFieldSpec.defaultValue)
    val placeholder: String? get() = rawFieldSpec.placeholder
    val required: Boolean get() = rawFieldSpec.required
    val validators: Array<JsSchemaValidator> get() = rawFieldSpec.validators.map { it.toJs() }.toTypedArray()
    val legacyKeys: Array<String> get() = rawFieldSpec.legacyKeys.toTypedArray()
    open val widgetHint: JsSchemaWidgetHint get() = JsSchemaWidgetHint.fromCommon(rawFieldSpec.widgetHint)
    val colSpan: Int? get() = rawFieldSpec.colSpan
}
