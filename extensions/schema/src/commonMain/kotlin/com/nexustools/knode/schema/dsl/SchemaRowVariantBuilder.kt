package com.nexustools.knode.schema.dsl

import com.nexustools.knode.schema.SchemaFieldSpec
import com.nexustools.knode.schema.SchemaRowVariantSpec

/**
 * DSL scope for declaring slot fields within a single [SchemaRowVariantSpec].
 */
@SchemaDslMarker
class SchemaRowVariantBuilder : SchemaBuilderNodeScope() {
    internal fun buildSlotFields(): List<SchemaFieldSpec> =
        buildNodes().map { node ->
            node as? SchemaFieldSpec
                ?: error("Polymorphic row variants may only contain SchemaFieldSpec slot fields, got $node.")
        }
}
