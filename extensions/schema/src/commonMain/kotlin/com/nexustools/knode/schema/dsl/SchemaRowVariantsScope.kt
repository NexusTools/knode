package com.nexustools.knode.schema.dsl

import com.nexustools.knode.schema.SchemaFieldSpec
import com.nexustools.knode.schema.SchemaRowVariantSpec

/**
 * DSL scope for collecting variant templates inside a `polymorphicRowListField` block.
 */
@SchemaDslMarker
class SchemaRowVariantsScope {
    private val collected = mutableListOf<SchemaRowVariantSpec>()

    fun variant(
        id: String,
        label: String = id,
        block: SchemaRowVariantBuilder.() -> Unit
    ) {
        val builder = SchemaRowVariantBuilder().apply(block)
        collected.add(
            SchemaRowVariantSpec(
                id = id,
                label = label,
                slotFields = builder.buildSlotFields()
            )
        )
    }

    fun variant(
        id: String,
        label: String,
        slotFields: List<SchemaFieldSpec>
    ) {
        collected.add(SchemaRowVariantSpec(id = id, label = label, slotFields = slotFields))
    }

    internal fun buildVariants(): List<SchemaRowVariantSpec> = collected.toList()
}
