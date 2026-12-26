package com.nexustools.knode.codecs

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

internal actual object BinaryCodecRegistryStore {
    private val lock = KNodePlatformLock()
    @Volatile
    private var codecs: Map<KClass<*>, BinaryCodec<*>> = emptyMap()

    actual fun <T : Any> put(type: KClass<T>, codec: BinaryCodec<T>) {
        lock.withLock {
            val next = LinkedHashMap(codecs)
            next[type] = codec
            codecs = next
        }
    }

    actual fun remove(type: KClass<*>) {
        lock.withLock {
            if (type in codecs) {
                val next = LinkedHashMap(codecs)
                next.remove(type)
                codecs = next
            }
        }
    }

    actual fun contains(type: KClass<*>): Boolean =
        codecs.containsKey(type)

    @Suppress("UNCHECKED_CAST")
    actual fun <T : Any> get(type: KClass<T>): BinaryCodec<T>? =
        codecs[type] as? BinaryCodec<T>
}
