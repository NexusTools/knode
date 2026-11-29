package com.nexustools.knode.modules.util

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.promise.KNodePromise

/**
 * Runtime type-checking predicates mirroring Node.js `util.types`.
 */
object UtilTypes {
    fun isBuffer(value: Any?): Boolean = value is KNodeBuffer

    fun isUint8Array(value: Any?): Boolean = value is ByteArray || value is KNodeBuffer

    fun isTypedArray(value: Any?): Boolean =
        value is KNodeBuffer ||
            value is ByteArray ||
            value is ShortArray ||
            value is IntArray ||
            value is LongArray ||
            value is FloatArray ||
            value is DoubleArray

    fun isAnyArrayBuffer(value: Any?): Boolean = value is ByteArray || value is KNodeBuffer

    fun isPromise(value: Any?): Boolean = value is KNodePromise<*>

    fun isRegExp(value: Any?): Boolean = value is Regex

    fun isMap(value: Any?): Boolean = value is Map<*, *>

    fun isSet(value: Any?): Boolean = value is Set<*>

    fun isList(value: Any?): Boolean = value is List<*>

    fun isNativeError(value: Any?): Boolean = value is Throwable

    fun isBoxedPrimitive(value: Any?): Boolean =
        value is Boolean || value is Number || value is String || value is Char

    fun isBooleanObject(value: Any?): Boolean = value is Boolean

    fun isNumberObject(value: Any?): Boolean = value is Number

    fun isStringObject(value: Any?): Boolean = value is String
}
