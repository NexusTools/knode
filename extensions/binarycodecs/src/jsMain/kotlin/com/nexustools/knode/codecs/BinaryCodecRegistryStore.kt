package com.nexustools.knode.codecs

import kotlin.reflect.KClass

internal actual object BinaryCodecRegistryStore {
    internal fun ensureGlobalRegistry(): dynamic = js(
        """
        (function() {
            var sym = Symbol.for('nexustools.binarycodecs.registry');
            var reg = globalThis[sym];
            if (!reg || typeof reg !== 'object') {
                reg = {
                    kotlinCodecs: new Map(),
                    jsCodecs: new Map(),
                    typeAdapters: new Map(),
                    objectFactories: new Map()
                };
                globalThis[sym] = reg;
            } else {
                if (!(reg.kotlinCodecs instanceof Map)) reg.kotlinCodecs = new Map();
                if (!(reg.jsCodecs instanceof Map)) reg.jsCodecs = new Map();
                if (!(reg.typeAdapters instanceof Map)) reg.typeAdapters = new Map();
                if (!(reg.objectFactories instanceof Map)) reg.objectFactories = new Map();
            }
            return reg;
        })()
        """
    )

    actual fun <T : Any> put(type: KClass<T>, codec: BinaryCodec<T>) {
        val reg = ensureGlobalRegistry()
        reg.kotlinCodecs.set(type, codec)
    }

    actual fun remove(type: KClass<*>) {
        val reg = ensureGlobalRegistry()
        reg.kotlinCodecs.delete(type)
    }

    actual fun contains(type: KClass<*>): Boolean {
        val reg = ensureGlobalRegistry()
        return reg.kotlinCodecs.has(type) as Boolean
    }

    @Suppress("UNCHECKED_CAST")
    actual fun <T : Any> get(type: KClass<T>): BinaryCodec<T>? {
        val reg = ensureGlobalRegistry()
        val found = reg.kotlinCodecs.get(type)
        return if (found == null || found === undefined) null else found as? BinaryCodec<T>
    }
}
