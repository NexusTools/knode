package com.nexustools.knode.schema

import kotlin.reflect.KClass

internal actual object PlatformSchemaRegistry {
    private val store = InMemorySchemaRegistryStore()

    actual fun register(descriptor: SchemaDescriptor<*>, modelClass: KClass<*>?) {
        store.register(descriptor, modelClass)
    }

    actual fun unregister(id: String) {
        store.unregister(id)
    }

    actual fun unregister(modelClass: KClass<*>) {
        store.unregister(modelClass)
    }

    actual fun getById(id: String): SchemaDescriptor<*>? = store.getById(id)

    actual fun <T : Any> getForClass(modelClass: KClass<T>): SchemaDescriptor<T>? =
        store.getForClass(modelClass)

    actual fun allDescriptors(): List<SchemaDescriptor<*>> = store.allDescriptors()

    actual fun clear() {
        store.clear()
    }
}
