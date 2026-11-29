package com.nexustools.knode.codecs

/**
 * Explicit reflection-free interface for serializing and deserializing multiplatform model objects
 * without relying on JVM/platform reflection.
 */
interface BinarySerializableObject {
    fun toBinaryMap(): Map<String, Any?>

    fun fromBinaryFields(fields: Map<String, BinaryValue>): Any? = null
}
