package com.nexustools.knode.codecs

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.reflect.KClass

/**
 * Thread-safe multiplatform registry mapping Kotlin classes to their reflection-free [BinaryCodec]s.
 */
object BinaryCodecRegistry {

    private val lock = KNodePlatformLock()
    private val codecs = mutableMapOf<KClass<*>, BinaryCodec<*>>()

    fun <T : Any> register(type: KClass<T>, codec: BinaryCodec<T>) {
        lock.withLock {
            codecs[type] = codec
        }
    }

    inline fun <reified T : Any> register(codec: BinaryCodec<T>) {
        register(T::class, codec)
    }

    fun unregister(type: KClass<*>) {
        lock.withLock {
            codecs.remove(type)
        }
    }

    inline fun <reified T : Any> unregister() {
        unregister(T::class)
    }

    fun hasCodec(type: KClass<*>): Boolean =
        lock.withLock { codecs.containsKey(type) }

    inline fun <reified T : Any> hasCodec(): Boolean =
        hasCodec(T::class)

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> codecFor(type: KClass<T>): BinaryCodec<T>? =
        lock.withLock { codecs[type] as? BinaryCodec<T> }

    @Suppress("UNCHECKED_CAST")
    fun encode(value: Any): BinaryValue? {
        val codec = lock.withLock { codecs[value::class] as? BinaryCodec<Any> } ?: return null
        return codec.encode(value)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> encode(value: T, type: KClass<T>): BinaryValue? {
        val codec = lock.withLock {
            (codecs[type] ?: codecs[value::class]) as? BinaryCodec<T>
        } ?: return null
        return codec.encode(value)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> decode(type: KClass<T>, value: BinaryValue): T? {
        if (value.isNull) return null
        val codec = lock.withLock { codecs[type] as? BinaryCodec<T> } ?: return null
        return codec.decode(value)
    }

    internal fun ensureInitialized() {
        // Trigger static initialization when loaded via native extension registration.
    }
}
