package com.nexustools.knode.codecs

/**
 * Marks a Kotlin class or `data class` for compile-time reflection-free [BinaryCodec] generation
 * and registration in [BinaryCodecRegistry].
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
annotation class BinarySerializable
