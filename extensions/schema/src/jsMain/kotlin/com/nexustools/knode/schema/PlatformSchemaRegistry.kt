package com.nexustools.knode.schema

import kotlin.reflect.KClass

private fun resolveGlobalSchemaRegistryStore(): dynamic = js(
    """
    (function() {
        var sym = Symbol.for("nexustools.schema.registry");
        var root = typeof globalThis !== "undefined" ? globalThis : (typeof self !== "undefined" ? self : window);
        var store = root[sym];
        if (!store || typeof store !== "object") {
            store = { byId: new Map(), byClass: new Map() };
            root[sym] = store;
        } else {
            if (!(store.byId instanceof Map)) store.byId = new Map();
            if (!(store.byClass instanceof Map)) store.byClass = new Map();
        }
        return store;
    })()
    """
)

internal actual object PlatformSchemaRegistry {
    actual fun register(descriptor: SchemaDescriptor<*>, modelClass: KClass<*>?) {
        val store = resolveGlobalSchemaRegistryStore()
        store.byId.set(descriptor.schema.id, descriptor)
        if (modelClass != null) {
            store.byClass.set(modelClass, descriptor)
        }
    }

    actual fun unregister(id: String) {
        val store = resolveGlobalSchemaRegistryStore()
        store.byId.delete(id)
        val keysToRemove = mutableListOf<Any?>()
        store.byClass.forEach({ value: dynamic, key: dynamic ->
            val desc = value.unsafeCast<SchemaDescriptor<*>>()
            if (desc.schema.id == id) {
                keysToRemove.add(key)
            }
        })
        for (key in keysToRemove) {
            store.byClass.delete(key)
        }
    }

    actual fun unregister(modelClass: KClass<*>) {
        resolveGlobalSchemaRegistryStore().byClass.delete(modelClass)
    }

    actual fun getById(id: String): SchemaDescriptor<*>? {
        val value = resolveGlobalSchemaRegistryStore().byId.get(id)
        return if (value == null || jsTypeOf(value) == "undefined") {
            null
        } else {
            value.unsafeCast<SchemaDescriptor<*>>()
        }
    }

    @Suppress("UNCHECKED_CAST")
    actual fun <T : Any> getForClass(modelClass: KClass<T>): SchemaDescriptor<T>? {
        val value = resolveGlobalSchemaRegistryStore().byClass.get(modelClass)
        return if (value == null || jsTypeOf(value) == "undefined") {
            null
        } else {
            value.unsafeCast<SchemaDescriptor<T>>()
        }
    }

    actual fun allDescriptors(): List<SchemaDescriptor<*>> {
        val result = ArrayList<SchemaDescriptor<*>>()
        resolveGlobalSchemaRegistryStore().byId.forEach({ value: dynamic ->
            result.add(value.unsafeCast<SchemaDescriptor<*>>())
        })
        return result
    }

    actual fun clear() {
        val store = resolveGlobalSchemaRegistryStore()
        store.byId.clear()
        store.byClass.clear()
    }
}
