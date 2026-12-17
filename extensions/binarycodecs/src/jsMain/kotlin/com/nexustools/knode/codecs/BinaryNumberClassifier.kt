package com.nexustools.knode.codecs

@JsName("Math")
private external object JsMath {
    fun fround(x: Double): Double
}

/**
 * Kotlin/JS compiles `Byte`, `Short`, `Int`, `Float`, and `Double` to unboxed JS `number`s,
 * making `is Byte` / `is Short` / `is Int` / `is Float` / `is Double` identical `typeof === 'number'` checks.
 * Classify finite integers into exact-width signed types and preserve non-integers / `-0.0` / non-finite
 * values as IEEE-754 floats instead of truncating every JS number to `INT8`.
 */
internal actual fun classifyNumberToBinaryValue(value: Number): BinaryValue {
    if (value is Long) return BinaryValue.ofInt64(value)
    val d = value.toDouble()
    if (!d.isFinite()) return BinaryValue.ofFloat64(d)
    val isNegativeZero = d == 0.0 && (1.0 / d) < 0.0
    if (d % 1.0 == 0.0 && !isNegativeZero) {
        return when {
            d >= Byte.MIN_VALUE && d <= Byte.MAX_VALUE -> BinaryValue.ofInt8(d.toInt().toByte())
            d >= Short.MIN_VALUE && d <= Short.MAX_VALUE -> BinaryValue.ofInt16(d.toInt().toShort())
            d >= Int.MIN_VALUE && d <= Int.MAX_VALUE -> BinaryValue.ofInt32(d.toInt())
            else -> BinaryValue.ofFloat64(d)
        }
    }
    return if (JsMath.fround(d) == d) {
        BinaryValue.ofFloat32(d.toFloat())
    } else {
        BinaryValue.ofFloat64(d)
    }
}
