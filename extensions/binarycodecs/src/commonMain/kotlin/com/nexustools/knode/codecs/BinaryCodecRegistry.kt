package com.nexustools.knode.codecs

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

/**
 * Thread-safe multiplatform registry mapping Kotlin classes to their reflection-free [BinaryCodec]s.
 */
object BinaryCodecRegistry {

    private val lock = KNodePlatformLock()
    @Volatile
    private var codecs: Map<KClass<*>, BinaryCodec<*>> = emptyMap()

    fun <T : Any> register(type: KClass<T>, codec: BinaryCodec<T>) {
        lock.withLock {
            val next = LinkedHashMap(codecs)
            next[type] = codec
            codecs = next
        }
    }

    inline fun <reified T : Any> register(codec: BinaryCodec<T>) {
        register(T::class, codec)
    }

    fun unregister(type: KClass<*>) {
        lock.withLock {
            if (type in codecs) {
                val next = LinkedHashMap(codecs)
                next.remove(type)
                codecs = next
            }
        }
    }

    inline fun <reified T : Any> unregister() {
        unregister(T::class)
    }

    fun hasCodec(type: KClass<*>): Boolean =
        codecs.containsKey(type)

    inline fun <reified T : Any> hasCodec(): Boolean =
        hasCodec(T::class)

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> codecFor(type: KClass<T>): BinaryCodec<T>? =
        codecs[type] as? BinaryCodec<T>

    @Suppress("UNCHECKED_CAST")
    fun encode(value: Any): BinaryValue? {
        val codec = codecs[value::class] as? BinaryCodec<Any> ?: return null
        return codec.encode(value)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> encode(value: T, type: KClass<T>): BinaryValue? {
        val snapshot = codecs
        val codec = (snapshot[type] ?: snapshot[value::class]) as? BinaryCodec<T> ?: return null
        return codec.encode(value)
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> decode(type: KClass<T>, value: BinaryValue): T? {
        if (value.isNull) return null
        val codec = codecs[type] as? BinaryCodec<T> ?: return null
        return codec.decode(value)
    }

    internal fun ensureInitialized() {
        // Trigger static initialization when loaded via native extension registration.
    }
}
