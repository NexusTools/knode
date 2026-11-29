package com.nexustools.knode.codecs

import kotlin.reflect.KClass

/**
 * Platform-specific object field introspection and instantiation helper for [BinaryObjectCodec].
 */
internal expect object BinaryObjectReflector {
    fun extractObjectFields(instance: Any): Map<String, Any?>?

    fun <T : Any> instantiateObject(
        targetClass: KClass<T>,
        fields: Map<String, BinaryValue>,
        defaultValue: T?
    ): T?

    fun <T : Any> resolveEnumConstant(
        targetClass: KClass<T>,
        name: String,
        defaultValue: T?
    ): T?
}
