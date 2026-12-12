package com.nexustools.knode.schema

import com.nexustools.knode.codecs.BinaryValue

/**
 * Compile-time generated (or hand-written) typed descriptor binding a Kotlin data class [T]
 * to its [ObjectSchema], value-map codecs, binary codecs, and JSON codecs.
 */
interface SchemaDescriptor<T : Any> {
    val schema: ObjectSchema
    fun defaultInstance(): T
    fun toValueMap(instance: T): Map<String, Any?>
    fun fromValueMap(values: Map<String, Any?>): T
    fun toBinaryValue(instance: T): BinaryValue
    fun fromBinaryValue(value: BinaryValue): T
    fun toJson(instance: T): String
    fun fromJson(json: String): T
}
