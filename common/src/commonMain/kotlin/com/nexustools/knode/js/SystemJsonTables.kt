package com.nexustools.knode.js

import kotlin.math.truncate

internal object SystemJsonTables {
    const val MAX_JSON_DEPTH = 2048
    const val MAX_SAFE_INTEGER = 9007199254740991.0

    const val KIND_OBJ = 0
    const val KIND_ARR = 1

    const val CTX_VALUE = 0
    const val CTX_OBJ_KEY_OR_CLOSE = 1
    const val CTX_OBJ_KEY = 2
    const val CTX_OBJ_COLON = 3
    const val CTX_AFTER_OBJ_VALUE = 4
    const val CTX_ARR_VALUE_OR_CLOSE = 5
    const val CTX_AFTER_ARR_VALUE = 6
    const val CTX_END = 7
    const val CTX_COUNT = 8

    // Contiguous 0..14 route IDs so `when (route)` compiles to a dense tableswitch.
    const val R_WS = 0
    const val R_OPEN_OBJ = 1
    const val R_CLOSE_OBJ = 2
    const val R_OPEN_ARR = 3
    const val R_CLOSE_ARR = 4
    const val R_STRING = 5
    const val R_TRUE = 6
    const val R_FALSE = 7
    const val R_NULL = 8
    const val R_NUMBER = 9
    const val R_OBJ_KEY = 10
    const val R_OBJ_COLON = 11
    const val R_OBJ_COMMA = 12
    const val R_ARR_COMMA = 13
    const val R_INVALID = 14

    const val STR_NORMAL = 0
    const val STR_QUOTE = 1
    const val STR_ESCAPE = 2
    const val STR_CTRL = 3

    const val ESC_NONE = 0
    const val ESC_QUOTE = 1
    const val ESC_BACKSLASH = 2
    const val ESC_BS = 3
    const val ESC_FF = 4
    const val ESC_LF = 5
    const val ESC_CR = 6
    const val ESC_TAB = 7
    const val ESC_CTRL = 8

    val WHITESPACE = ByteArray(256).apply {
        this[' '.code] = 1
        this['\t'.code] = 1
        this['\n'.code] = 1
        this['\r'.code] = 1
    }

    val STR_CLASS = ByteArray(256).apply {
        for (i in 0 until 0x20) {
            this[i] = STR_CTRL.toByte()
        }
        this['"'.code] = STR_QUOTE.toByte()
        this['\\'.code] = STR_ESCAPE.toByte()
    }

    val ASCII_ESCAPE = ByteArray(128).apply {
        for (i in 0 until 0x20) {
            this[i] = ESC_CTRL.toByte()
        }
        this['"'.code] = ESC_QUOTE.toByte()
        this['\\'.code] = ESC_BACKSLASH.toByte()
        this['\b'.code] = ESC_BS.toByte()
        this['\u000C'.code] = ESC_FF.toByte()
        this['\n'.code] = ESC_LF.toByte()
        this['\r'.code] = ESC_CR.toByte()
        this['\t'.code] = ESC_TAB.toByte()
    }

    val HEX_NIBBLES = IntArray(128) { -1 }.apply {
        for (c in '0'..'9') this[c.code] = c.code - '0'.code
        for (c in 'a'..'f') this[c.code] = 10 + (c.code - 'a'.code)
        for (c in 'A'..'F') this[c.code] = 10 + (c.code - 'A'.code)
    }

    val POW10 = DoubleArray(23).apply {
        this[0] = 1e0
        this[1] = 1e1
        this[2] = 1e2
        this[3] = 1e3
        this[4] = 1e4
        this[5] = 1e5
        this[6] = 1e6
        this[7] = 1e7
        this[8] = 1e8
        this[9] = 1e9
        this[10] = 1e10
        this[11] = 1e11
        this[12] = 1e12
        this[13] = 1e13
        this[14] = 1e14
        this[15] = 1e15
        this[16] = 1e16
        this[17] = 1e17
        this[18] = 1e18
        this[19] = 1e19
        this[20] = 1e20
        this[21] = 1e21
        this[22] = 1e22
    }

    val ROUTES = ByteArray(CTX_COUNT * 256) { R_INVALID.toByte() }.apply {
        for (ctx in 0 until CTX_COUNT) {
            val base = ctx shl 8
            this[base or ' '.code] = R_WS.toByte()
            this[base or '\t'.code] = R_WS.toByte()
            this[base or '\n'.code] = R_WS.toByte()
            this[base or '\r'.code] = R_WS.toByte()
        }

        installValueRoutes(this, CTX_VALUE shl 8)
        installValueRoutes(this, CTX_ARR_VALUE_OR_CLOSE shl 8)
        this[(CTX_ARR_VALUE_OR_CLOSE shl 8) or ']'.code] = R_CLOSE_ARR.toByte()

        this[(CTX_OBJ_KEY_OR_CLOSE shl 8) or '"'.code] = R_OBJ_KEY.toByte()
        this[(CTX_OBJ_KEY_OR_CLOSE shl 8) or '}'.code] = R_CLOSE_OBJ.toByte()

        this[(CTX_OBJ_KEY shl 8) or '"'.code] = R_OBJ_KEY.toByte()

        this[(CTX_OBJ_COLON shl 8) or ':'.code] = R_OBJ_COLON.toByte()

        this[(CTX_AFTER_OBJ_VALUE shl 8) or ','.code] = R_OBJ_COMMA.toByte()
        this[(CTX_AFTER_OBJ_VALUE shl 8) or '}'.code] = R_CLOSE_OBJ.toByte()

        this[(CTX_AFTER_ARR_VALUE shl 8) or ','.code] = R_ARR_COMMA.toByte()
        this[(CTX_AFTER_ARR_VALUE shl 8) or ']'.code] = R_CLOSE_ARR.toByte()
    }

    private fun installValueRoutes(table: ByteArray, base: Int) {
        table[base or '{'.code] = R_OPEN_OBJ.toByte()
        table[base or '['.code] = R_OPEN_ARR.toByte()
        table[base or '"'.code] = R_STRING.toByte()
        table[base or 't'.code] = R_TRUE.toByte()
        table[base or 'f'.code] = R_FALSE.toByte()
        table[base or 'n'.code] = R_NULL.toByte()
        table[base or '-'.code] = R_NUMBER.toByte()
        for (d in '0'..'9') {
            table[base or d.code] = R_NUMBER.toByte()
        }
    }

    fun doubleToKotlinNumber(value: Double): Number {
        if (!value.isFinite()) return value
        if (value == 0.0) {
            return if (1.0 / value > 0.0) 0 else value
        }
        if (value >= Int.MIN_VALUE.toDouble() &&
            value <= Int.MAX_VALUE.toDouble() &&
            truncate(value) == value
        ) {
            return value.toInt()
        }
        return value
    }
}
