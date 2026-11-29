package com.nexustools.knode.codecs

/**
 * Tagged node kind for [BinaryValue] trees.
 */
enum class BinaryValueKind {
    NULL,
    BOOLEAN,
    INT8,
    INT16,
    INT32,
    INT64,
    UINT64,
    FLOAT32,
    FLOAT64,
    STRING,
    BYTES,
    DATE,
    UID,
    ARRAY,
    MAP,
    OBJECT;

    val isInteger: Boolean
        get() = when (this) {
            INT8, INT16, INT32, INT64, UINT64 -> true
            else -> false
        }

    val isFloatingPoint: Boolean
        get() = this == FLOAT32 || this == FLOAT64

    val isNumeric: Boolean
        get() = isInteger || isFloatingPoint

    val isContainer: Boolean
        get() = this == ARRAY || this == MAP || this == OBJECT
}
