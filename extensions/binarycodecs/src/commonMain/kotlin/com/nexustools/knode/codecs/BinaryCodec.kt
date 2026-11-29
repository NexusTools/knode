package com.nexustools.knode.codecs

/**
 * Reflection-free multiplatform codec encoding and decoding instances of [T] to and from [BinaryValue].
 */
interface BinaryCodec<T : Any> {
    fun encode(value: T): BinaryValue
    fun decode(value: BinaryValue): T
}
