package com.nexustools.knode.codecs

import kotlin.reflect.KClass

/**
 * Thread-safe multiplatform registry mapping Kotlin classes to their reflection-free [BinaryCodec]s.
 */
object BinaryCodecRegistry {

    fun <T : Any> register(type: KClass<T>, codec: BinaryCodec<T>) {
        BinaryCodecRegistryStore.put(type, codec)
    }

    inline fun <reified T : Any> register(codec: BinaryCodec<T>) {
        register(T::class, codec)
    }

    fun unregister(type: KClass<*>) {
        BinaryCodecRegistryStore.remove(type)
    }

    inline fun <reified T : Any> unregister() {
        unregister(T::class)
    }

    fun hasCodec(type: KClass<*>): Boolean =
        BinaryCodecRegistryStore.contains(type)

    inline fun <reified T : Any> hasCodec(): Boolean =
        hasCodec(T::class)

    fun <T : Any> codecFor(type: KClass<T>): BinaryCodec<T>? =
        BinaryCodecRegistryStore.get(type)

    @Suppress("UNCHECKED_CAST")
    fun encode(value: Any): BinaryValue? {
        val codec = BinaryCodecRegistryStore.get(value::class as KClass<Any>) ?: return null
        return codec.encode(value)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> encode(value: T, type: KClass<T>): BinaryValue? {
        val codec = BinaryCodecRegistryStore.get(type)
            ?: BinaryCodecRegistryStore.get(value::class as KClass<T>)
            ?: return null
        return codec.encode(value)
    }

    fun <T : Any> decode(type: KClass<T>, value: BinaryValue): T? {
        if (value.isNull) return null
        val codec = BinaryCodecRegistryStore.get(type) ?: return null
        return codec.decode(value)
    }

    internal fun ensureInitialized() {
        // Trigger static initialization when loaded via native extension registration.
    }
}
