package com.nexustools.knode.codecs

import kotlin.reflect.KClass

internal actual object BinaryObjectReflector {
    actual fun extractObjectFields(instance: Any): Map<String, Any?>? = null

    actual fun <T : Any> instantiateObject(
        targetClass: KClass<T>,
        fields: Map<String, BinaryValue>,
        defaultValue: T?
    ): T? = defaultValue

    actual fun <T : Any> resolveEnumConstant(
        targetClass: KClass<T>,
        name: String,
        defaultValue: T?
    ): T? = defaultValue
}
