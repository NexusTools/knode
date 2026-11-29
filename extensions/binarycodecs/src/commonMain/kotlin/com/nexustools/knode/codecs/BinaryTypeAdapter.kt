package com.nexustools.knode.codecs

/**
 * Pluggable custom serializer/deserializer for converting [T] to and from [BinaryValue].
 */
interface BinaryTypeAdapter<T : Any> {
    fun toValue(value: T): BinaryValue
    fun fromValue(value: BinaryValue): T
}
