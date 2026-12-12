package com.nexustools.knode.schema

/**
 * Pluggable external color adapter allowing UI frameworks (such as GenericUI's `RgbaColor`)
 * to participate in [SchemaValueCodec], [SchemaJsonCodec], and [SchemaBinaryCodec] conversions
 * without coupling KNode to external color types.
 */
interface SchemaColorConverter {
    fun canConvert(value: Any): Boolean
    fun toRgbaComponents(value: Any): IntArray?
    fun fromRgbaComponents(r: Int, g: Int, b: Int, a: Int): Any
}
