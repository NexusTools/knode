package com.nexustools.knode.codecs.js

import com.nexustools.knode.codecs.BinaryValueKind
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@OptIn(ExperimentalJsExport::class)
@JsExport
@JsName("BinaryValueKind")
enum class JsBinaryValueKind {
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

    @JsExport.Ignore
    fun toCommon(): BinaryValueKind = when (this) {
        NULL -> BinaryValueKind.NULL
        BOOLEAN -> BinaryValueKind.BOOLEAN
        INT8 -> BinaryValueKind.INT8
        INT16 -> BinaryValueKind.INT16
        INT32 -> BinaryValueKind.INT32
        INT64 -> BinaryValueKind.INT64
        UINT64 -> BinaryValueKind.UINT64
        FLOAT32 -> BinaryValueKind.FLOAT32
        FLOAT64 -> BinaryValueKind.FLOAT64
        STRING -> BinaryValueKind.STRING
        BYTES -> BinaryValueKind.BYTES
        DATE -> BinaryValueKind.DATE
        UID -> BinaryValueKind.UID
        ARRAY -> BinaryValueKind.ARRAY
        MAP -> BinaryValueKind.MAP
        OBJECT -> BinaryValueKind.OBJECT
    }

    companion object {
        @JsExport.Ignore
        fun fromCommon(kind: BinaryValueKind): JsBinaryValueKind = when (kind) {
            BinaryValueKind.NULL -> NULL
            BinaryValueKind.BOOLEAN -> BOOLEAN
            BinaryValueKind.INT8 -> INT8
            BinaryValueKind.INT16 -> INT16
            BinaryValueKind.INT32 -> INT32
            BinaryValueKind.INT64 -> INT64
            BinaryValueKind.UINT64 -> UINT64
            BinaryValueKind.FLOAT32 -> FLOAT32
            BinaryValueKind.FLOAT64 -> FLOAT64
            BinaryValueKind.STRING -> STRING
            BinaryValueKind.BYTES -> BYTES
            BinaryValueKind.DATE -> DATE
            BinaryValueKind.UID -> UID
            BinaryValueKind.ARRAY -> ARRAY
            BinaryValueKind.MAP -> MAP
            BinaryValueKind.OBJECT -> OBJECT
        }
    }
}
