package com.nexustools.knode.js

internal object SystemJsonParser {
    fun parse(text: String): Any? {
        val routes = SystemJsonTables.ROUTES
        val ws = SystemJsonTables.WHITESPACE
        val strClass = SystemJsonTables.STR_CLASS
        val pow10 = SystemJsonTables.POW10

        val len = text.length
        var p = 0
        var ctx = SystemJsonTables.CTX_VALUE
        var depth = 0
        val containers = arrayOfNulls<Any>(SystemJsonTables.MAX_JSON_DEPTH)
        val kinds = IntArray(SystemJsonTables.MAX_JSON_DEPTH)
        val keys = arrayOfNulls<String>(SystemJsonTables.MAX_JSON_DEPTH)

        var rootResult: Any? = null
        var keyCache: JsonKeyCache? = null
        var escapePos: IntArray? = null

        var hasValue = false
        var parsedValue: Any? = null

        while (p < len) {
            val c = text[p].code
            val route = if (c < 256) routes[(ctx shl 8) or c].toInt() else SystemJsonTables.R_INVALID
            when (route) {
                SystemJsonTables.R_WS -> {
                    p++
                    while (p < len) {
                        val wc = text[p].code
                        if (wc >= 256 || ws[wc].toInt() == 0) break
                        p++
                    }
                }
                SystemJsonTables.R_OPEN_OBJ -> {
                    if (depth >= SystemJsonTables.MAX_JSON_DEPTH) {
                        throw syntaxError("Maximum JSON nesting depth exceeded", p)
                    }
                    containers[depth] = LinkedHashMap<String, Any?>()
                    kinds[depth] = SystemJsonTables.KIND_OBJ
                    depth++
                    p++
                    ctx = SystemJsonTables.CTX_OBJ_KEY_OR_CLOSE
                }
                SystemJsonTables.R_CLOSE_OBJ -> {
                    p++
                    depth--
                    parsedValue = containers[depth]
                    containers[depth] = null
                    hasValue = true
                }
                SystemJsonTables.R_OPEN_ARR -> {
                    if (depth >= SystemJsonTables.MAX_JSON_DEPTH) {
                        throw syntaxError("Maximum JSON nesting depth exceeded", p)
                    }
                    containers[depth] = ArrayList<Any?>()
                    kinds[depth] = SystemJsonTables.KIND_ARR
                    depth++
                    p++
                    ctx = SystemJsonTables.CTX_ARR_VALUE_OR_CLOSE
                }
                SystemJsonTables.R_CLOSE_ARR -> {
                    p++
                    depth--
                    parsedValue = containers[depth]
                    containers[depth] = null
                    hasValue = true
                }
                SystemJsonTables.R_STRING -> {
                    val start = p + 1
                    var q = start
                    while (q < len) {
                        val cc = text[q].code
                        if (cc < 256) {
                            val sc = strClass[cc].toInt()
                            if (sc != 0) {
                                if (sc == SystemJsonTables.STR_QUOTE) {
                                    parsedValue = text.substring(start, q)
                                    p = q + 1
                                    hasValue = true
                                    break
                                }
                                if (sc == SystemJsonTables.STR_ESCAPE) {
                                    val outPos = escapePos ?: IntArray(1).also { escapePos = it }
                                    parsedValue = parseEscapedString(text, start, q, len, outPos)
                                    p = outPos[0]
                                    hasValue = true
                                    break
                                }
                                throw syntaxError("Unescaped control character in JSON string", q)
                            }
                        }
                        q++
                    }
                    if (!hasValue) {
                        throw syntaxError("Unterminated string in JSON", len)
                    }
                }
                SystemJsonTables.R_TRUE -> {
                    if (p + 4 > len ||
                        text[p + 1] != 'r' ||
                        text[p + 2] != 'u' ||
                        text[p + 3] != 'e'
                    ) {
                        throw syntaxError("Unexpected token in JSON", p)
                    }
                    p += 4
                    parsedValue = true
                    hasValue = true
                }
                SystemJsonTables.R_FALSE -> {
                    if (p + 5 > len ||
                        text[p + 1] != 'a' ||
                        text[p + 2] != 'l' ||
                        text[p + 3] != 's' ||
                        text[p + 4] != 'e'
                    ) {
                        throw syntaxError("Unexpected token in JSON", p)
                    }
                    p += 5
                    parsedValue = false
                    hasValue = true
                }
                SystemJsonTables.R_NULL -> {
                    if (p + 4 > len ||
                        text[p + 1] != 'u' ||
                        text[p + 2] != 'l' ||
                        text[p + 3] != 'l'
                    ) {
                        throw syntaxError("Unexpected token in JSON", p)
                    }
                    p += 4
                    parsedValue = null
                    hasValue = true
                }
                SystemJsonTables.R_NUMBER -> {
                    val start = p
                    var neg = false
                    if (text[p] == '-') {
                        neg = true
                        p++
                        if (p >= len) {
                            throw syntaxError("Unexpected '-' in JSON number", p)
                        }
                    }
                    var mantissa = 0L
                    var sigDigits = 0
                    val firstDigit = text[p]
                    if (firstDigit == '0') {
                        p++
                        if (p < len && text[p] in '0'..'9') {
                            throw syntaxError("Leading zero in JSON number", p)
                        }
                    } else if (firstDigit in '1'..'9') {
                        while (p < len) {
                            val d = text[p]
                            if (d < '0' || d > '9') break
                            if (sigDigits < 18) {
                                mantissa = mantissa * 10L + (d.code - 48)
                            }
                            sigDigits++
                            p++
                        }
                    } else {
                        throw syntaxError("Invalid JSON number", p)
                    }
                    var hasFraction = false
                    var fracDigits = 0
                    if (p < len && text[p] == '.') {
                        hasFraction = true
                        p++
                        if (p >= len || text[p] < '0' || text[p] > '9') {
                            throw syntaxError("Expected digit after decimal point in JSON number", p)
                        }
                        while (p < len) {
                            val d = text[p]
                            if (d < '0' || d > '9') break
                            if (mantissa != 0L || d != '0') {
                                if (sigDigits < 18) {
                                    mantissa = mantissa * 10L + (d.code - 48)
                                }
                                sigDigits++
                            }
                            fracDigits++
                            p++
                        }
                    }
                    var hasExponent = false
                    var expVal = 0L
                    if (p < len && (text[p] == 'e' || text[p] == 'E')) {
                        hasExponent = true
                        p++
                        var expNeg = false
                        if (p < len && (text[p] == '+' || text[p] == '-')) {
                            expNeg = text[p] == '-'
                            p++
                        }
                        if (p >= len || text[p] < '0' || text[p] > '9') {
                            throw syntaxError("Expected exponent digit in JSON number", p)
                        }
                        var rawExp = 0L
                        while (p < len) {
                            val d = text[p]
                            if (d < '0' || d > '9') break
                            if (rawExp < 1_000_000L) {
                                rawExp = rawExp * 10L + (d.code - 48)
                            }
                            p++
                        }
                        expVal = if (expNeg) -rawExp else rawExp
                    }

                    if (!hasFraction && !hasExponent && sigDigits <= 18) {
                        if (mantissa == 0L) {
                            parsedValue = if (neg) -0.0 else 0
                        } else {
                            val signed = if (neg) -mantissa else mantissa
                            parsedValue = if (signed >= Int.MIN_VALUE && signed <= Int.MAX_VALUE) {
                                signed.toInt()
                            } else {
                                signed.toDouble()
                            }
                        }
                    } else {
                        val effectiveExp = expVal - fracDigits.toLong()
                        val d = if (mantissa == 0L) {
                            if (neg) -0.0 else 0.0
                        } else if (sigDigits <= 15 && effectiveExp >= -22L && effectiveExp <= 22L) {
                            val e = effectiveExp.toInt()
                            val absDouble = when {
                                e == 0 -> mantissa.toDouble()
                                e > 0 -> mantissa.toDouble() * pow10[e]
                                else -> mantissa.toDouble() / pow10[-e]
                            }
                            if (neg) -absDouble else absDouble
                        } else {
                            val raw = text.substring(start, p)
                            raw.toDoubleOrNull()
                                ?: throw syntaxError("Invalid JSON number '$raw'", start)
                        }
                        parsedValue = SystemJsonTables.doubleToKotlinNumber(d)
                    }
                    hasValue = true
                }
                SystemJsonTables.R_OBJ_KEY -> {
                    val start = p + 1
                    var q = start
                    var hash = 0
                    var keyDone = false
                    while (q < len) {
                        val cc = text[q].code
                        if (cc < 256) {
                            val sc = strClass[cc].toInt()
                            if (sc != 0) {
                                if (sc == SystemJsonTables.STR_QUOTE) {
                                    val keyLen = q - start
                                    p = q + 1
                                    keys[depth - 1] = if (keyLen <= JsonKeyCache.MAX_CACHED_KEY_LENGTH) {
                                        val cache = keyCache ?: JsonKeyCache().also { keyCache = it }
                                        cache.getOrPut(text, start, keyLen, hash)
                                    } else {
                                        text.substring(start, q)
                                    }
                                    ctx = SystemJsonTables.CTX_OBJ_COLON
                                    keyDone = true
                                    break
                                }
                                if (sc == SystemJsonTables.STR_ESCAPE) {
                                    val outPos = escapePos ?: IntArray(1).also { escapePos = it }
                                    keys[depth - 1] = parseEscapedString(text, start, q, len, outPos)
                                    p = outPos[0]
                                    ctx = SystemJsonTables.CTX_OBJ_COLON
                                    keyDone = true
                                    break
                                }
                                throw syntaxError("Unescaped control character in JSON string", q)
                            }
                        }
                        hash = 31 * hash + cc
                        q++
                    }
                    if (!keyDone) {
                        throw syntaxError("Unterminated string in JSON", len)
                    }
                }
                SystemJsonTables.R_OBJ_COLON -> {
                    p++
                    ctx = SystemJsonTables.CTX_VALUE
                }
                SystemJsonTables.R_OBJ_COMMA -> {
                    p++
                    ctx = SystemJsonTables.CTX_OBJ_KEY
                }
                SystemJsonTables.R_ARR_COMMA -> {
                    p++
                    ctx = SystemJsonTables.CTX_VALUE
                }
                else -> {
                    when (ctx) {
                        SystemJsonTables.CTX_END ->
                            throw syntaxError("Unexpected non-whitespace character '${text[p]}' after JSON data", p)
                        SystemJsonTables.CTX_OBJ_KEY_OR_CLOSE,
                        SystemJsonTables.CTX_OBJ_KEY ->
                            throw syntaxError("Expected property name string in JSON object", p)
                        SystemJsonTables.CTX_OBJ_COLON ->
                            throw syntaxError("Expected ':' after property name in JSON object", p)
                        SystemJsonTables.CTX_AFTER_OBJ_VALUE ->
                            throw syntaxError("Expected ',' or '}' in JSON object", p)
                        SystemJsonTables.CTX_AFTER_ARR_VALUE ->
                            throw syntaxError("Expected ',' or ']' in JSON array", p)
                        else ->
                            throw syntaxError("Unexpected token '${text[p]}' in JSON", p)
                    }
                }
            }

            if (hasValue) {
                hasValue = false
                if (depth == 0) {
                    rootResult = parsedValue
                    ctx = SystemJsonTables.CTX_END
                } else {
                    val top = depth - 1
                    if (kinds[top] == SystemJsonTables.KIND_OBJ) {
                        @Suppress("UNCHECKED_CAST")
                        (containers[top] as MutableMap<String, Any?>)[keys[top]!!] = parsedValue
                        keys[top] = null
                        ctx = SystemJsonTables.CTX_AFTER_OBJ_VALUE
                    } else {
                        @Suppress("UNCHECKED_CAST")
                        (containers[top] as MutableList<Any?>).add(parsedValue)
                        ctx = SystemJsonTables.CTX_AFTER_ARR_VALUE
                    }
                }
            }
        }

        return when (ctx) {
            SystemJsonTables.CTX_END -> rootResult
            SystemJsonTables.CTX_VALUE -> throw syntaxError("Unexpected end of JSON input", len)
            SystemJsonTables.CTX_OBJ_KEY_OR_CLOSE,
            SystemJsonTables.CTX_OBJ_KEY -> throw syntaxError("Expected property name string in JSON object", len)
            SystemJsonTables.CTX_OBJ_COLON -> throw syntaxError("Expected ':' after property name in JSON object", len)
            SystemJsonTables.CTX_AFTER_OBJ_VALUE -> throw syntaxError("Unterminated JSON object", len)
            SystemJsonTables.CTX_ARR_VALUE_OR_CLOSE -> throw syntaxError("Unexpected end of JSON input", len)
            else -> throw syntaxError("Unterminated JSON array", len)
        }
    }

    private fun parseEscapedString(
        text: String,
        start: Int,
        firstEscape: Int,
        len: Int,
        posOut: IntArray
    ): String {
        val hexTbl = SystemJsonTables.HEX_NIBBLES
        val sb = StringBuilder()
        if (firstEscape > start) {
            sb.append(text, start, firstEscape)
        }
        var q = firstEscape
        while (q < len) {
            val ch = text[q++]
            when {
                ch == '"' -> {
                    posOut[0] = q
                    return sb.toString()
                }
                ch == '\\' -> {
                    if (q >= len) {
                        throw syntaxError("Unterminated escape sequence in JSON string", q)
                    }
                    when (val esc = text[q++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (q + 4 > len) {
                                throw syntaxError("Incomplete unicode escape sequence in JSON string", q)
                            }
                            var code = 0
                            for (k in 0 until 4) {
                                val hc = text[q + k]
                                val hcc = hc.code
                                val h = if (hcc < 128) hexTbl[hcc] else -1
                                if (h < 0) {
                                    throw syntaxError("Invalid hex digit '$hc' in unicode escape", q + k)
                                }
                                code = (code shl 4) or h
                            }
                            q += 4
                            sb.append(code.toChar())
                        }
                        else -> throw syntaxError("Bad escaped character '\\$esc' in JSON string", q - 1)
                    }
                }
                ch.code < 0x20 -> throw syntaxError("Unescaped control character in JSON string", q - 1)
                else -> sb.append(ch)
            }
        }
        throw syntaxError("Unterminated string in JSON", len)
    }

    private fun syntaxError(message: String, errPos: Int): SyntaxError =
        SyntaxError(message = "$message at position $errPos", code = "ERR_JSON_SYNTAX")
}
