@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.dsl.SchemaRowVariantBuilder

@JsExport
@JsName("SchemaRowVariantBuilder")
class JsSchemaRowVariantBuilder : JsSchemaBuilderNodeScope() {
    @JsExport.Ignore
    override val rawScope: SchemaRowVariantBuilder = SchemaRowVariantBuilder()

    @JsExport.Ignore
    internal fun buildSlotFields() = rawScope.buildSlotFields()
}
