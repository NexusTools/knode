package com.nexustools.knode.schema

import kotlin.reflect.KClass

/**
 * Thread-safe KMP registry mapping schema IDs and model [KClass]es to [SchemaDescriptor]s.
 *
 * On JS targets, backed by `globalThis[Symbol.for("nexustools.schema.registry")]` so schema
 * descriptors remain shared across independent npm packages.
 */
object SchemaRegistry {

    fun register(descriptor: SchemaDescriptor<*>, modelClass: KClass<*>? = null) {
        PlatformSchemaRegistry.register(descriptor, modelClass)
    }

    inline fun <reified T : Any> register(descriptor: SchemaDescriptor<T>) {
        register(descriptor, T::class)
    }

    fun unregister(id: String) {
        PlatformSchemaRegistry.unregister(id)
    }

    fun unregister(modelClass: KClass<*>) {
        PlatformSchemaRegistry.unregister(modelClass)
    }

    fun getById(id: String): SchemaDescriptor<*>? = PlatformSchemaRegistry.getById(id)

    fun <T : Any> getForClass(modelClass: KClass<T>): SchemaDescriptor<T>? =
        PlatformSchemaRegistry.getForClass(modelClass)

    inline fun <reified T : Any> getForClass(): SchemaDescriptor<T>? =
        getForClass(T::class)

    fun allDescriptors(): List<SchemaDescriptor<*>> = PlatformSchemaRegistry.allDescriptors()

    fun clear() {
        PlatformSchemaRegistry.clear()
    }
}
