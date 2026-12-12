package com.nexustools.knode.schema

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue

/**
 * Pure Kotlin Multiplatform bridge converting [ObjectSchema] value maps directly to and from
 * `knode`'s [BinaryValue] AST.
 */
object SchemaBinaryCodec {

    fun toBinaryValue(schema: ObjectSchema, values: Map<String, Any?>): BinaryValue {
        val coerced = SchemaValueCodec.coerceObjectValues(schema, values)
        val entries = LinkedHashMap<String, BinaryValue>(coerced.size)
        for ((k, v) in coerced) {
            val normalized = SchemaValueCodec.tryExternalColorToHex(v) ?: v
            entries[k] = BinaryObjectCodec.toValue(normalized)
        }
        return BinaryValue.ofObject(entries)
    }

    fun fromBinaryValue(schema: ObjectSchema, value: BinaryValue?): LinkedHashMap<String, Any?> {
        if (value == null || value.isNull) {
            return schema.resolveDefaults()
        }
        val rawMap = LinkedHashMap<String, Any?>(value.mapEntries.size)
        for ((k, v) in value.mapEntries) {
            rawMap[k] = v.toPlainValue()
        }
        return SchemaValueCodec.coerceObjectValues(schema, rawMap)
    }
}
