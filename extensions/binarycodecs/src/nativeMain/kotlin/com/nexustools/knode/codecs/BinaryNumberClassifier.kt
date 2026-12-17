package com.nexustools.knode.codecs

internal actual fun classifyNumberToBinaryValue(value: Number): BinaryValue = when (value) {
    is Byte -> BinaryValue.ofInt8(value)
    is Short -> BinaryValue.ofInt16(value)
    is Int -> BinaryValue.ofInt32(value)
    is Long -> BinaryValue.ofInt64(value)
    is Float -> BinaryValue.ofFloat32(value)
    is Double -> BinaryValue.ofFloat64(value)
    else -> BinaryValue.ofFloat64(value.toDouble())
}
