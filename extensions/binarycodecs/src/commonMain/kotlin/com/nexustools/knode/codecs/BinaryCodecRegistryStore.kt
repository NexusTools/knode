package com.nexustools.knode.codecs

import kotlin.reflect.KClass

internal expect object BinaryCodecRegistryStore {
    fun <T : Any> put(type: KClass<T>, codec: BinaryCodec<T>)
    fun remove(type: KClass<*>)
    fun contains(type: KClass<*>): Boolean
    fun <T : Any> get(type: KClass<T>): BinaryCodec<T>?
}
