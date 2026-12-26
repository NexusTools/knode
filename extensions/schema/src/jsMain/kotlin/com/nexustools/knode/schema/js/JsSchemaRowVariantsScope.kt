@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.schema.js

import com.nexustools.knode.schema.SchemaRowVariantSpec

@JsExport
@JsName("SchemaRowVariantsScope")
class JsSchemaRowVariantsScope {
    private val collected = mutableListOf<JsSchemaRowVariantSpec>()

    fun variant(
        id: String,
        label: String = id,
        block: ((JsSchemaRowVariantBuilder) -> Unit)? = null
    ) {
        val builder = JsSchemaRowVariantBuilder()
        block?.invoke(builder)
        collected.add(
            wrapSchemaRowVariantSpec(
                SchemaRowVariantSpec(
                    id = id,
                    label = label,
                    slotFields = builder.buildSlotFields()
                )
            )
        )
    }

    fun variantFromFields(
        id: String,
        label: String = id,
        slotFields: Array<JsSchemaFieldSpec> = emptyArray()
    ) {
        collected.add(
            JsSchemaRowVariantSpec(
                id = id,
                label = label,
                slotFields = slotFields
            )
        )
    }

    @JsExport.Ignore
    internal fun buildVariants(): List<JsSchemaRowVariantSpec> = collected.toList()
}
