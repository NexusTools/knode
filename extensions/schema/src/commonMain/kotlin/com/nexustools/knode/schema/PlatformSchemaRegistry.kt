package com.nexustools.knode.schema

import kotlin.reflect.KClass

internal expect object PlatformSchemaRegistry {
    fun register(descriptor: SchemaDescriptor<*>, modelClass: KClass<*>?)
    fun unregister(id: String)
    fun unregister(modelClass: KClass<*>)
    fun getById(id: String): SchemaDescriptor<*>?
    fun <T : Any> getForClass(modelClass: KClass<T>): SchemaDescriptor<T>?
    fun allDescriptors(): List<SchemaDescriptor<*>>
    fun clear()
}
