package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Recursive-descent parser for TypeScript type expressions into structured [JsTypeNode] trees.
 */
object JsTypeParser {
    private val PRIMITIVE_TYPES = setOf(
        "i8", "i16", "i32", "i64",
        "u8", "u16", "u32", "u64",
        "f32", "f64",
        "number", "boolean", "string", "void", "bigint",
        "symbol", "object",
        "any", "unknown", "never", "null", "undefined"
    )

    private val BUILTIN_VALUE_TYPES = setOf(
        "Uint8Array", "Int8Array", "Uint16Array", "Int16Array",
        "Uint32Array", "Int32Array", "Float32Array", "Float64Array",
        "BigInt64Array", "BigUint64Array", "Uint8ClampedArray",
        "ArenaView", "DataView", "ArrayBuffer"
    )

    fun parse(raw: String, range: TextRange = TextRange.of(0, raw.length)): JsTypeNode {
        val trimmedStart = raw.indexOfFirst { !it.isWhitespace() }
        if (trimmedStart < 0) return JsTypeNode.Unknown(raw, range)
        val trimmedEnd = raw.indexOfLast { !it.isWhitespace() } + 1
        val text = raw.substring(trimmedStart, trimmedEnd)
        val baseOffset = range.start + trimmedStart
        val parser = Cursor(text, baseOffset)
        val node = parser.parseConditional()
        parser.skipWhitespace()
        return if (parser.isEof()) node else JsTypeNode.Unknown(text, TextRange.of(baseOffset, baseOffset + text.length))
    }

    private class Cursor(private val src: String, private val baseOffset: Int) {
        private var pos: Int = 0

        fun isEof(): Boolean = pos >= src.length

        private fun peek(offset: Int = 0): Char =
            if (pos + offset < src.length) src[pos + offset] else '\u0000'

        private fun rangeOf(start: Int, end: Int): TextRange =
            TextRange.of(baseOffset + start, baseOffset + end.coerceAtLeast(start))

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun matchChar(ch: Char): Boolean {
            skipWhitespace()
            if (pos < src.length && src[pos] == ch) {
                pos++
                return true
            }
            return false
        }

        private fun matchWord(word: String): Boolean {
            skipWhitespace()
            if (src.startsWith(word, pos)) {
                val after = pos + word.length
                if (after >= src.length || !isIdentPart(src[after])) {
                    pos = after
                    return true
                }
            }
            return false
        }

        private fun peekWord(word: String): Boolean {
            skipWhitespace()
            if (!src.startsWith(word, pos)) return false
            val after = pos + word.length
            return after >= src.length || !isIdentPart(src[after])
        }

        private fun isIdentStart(c: Char): Boolean = c.isLetter() || c == '_' || c == '$'
        private fun isIdentPart(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

        private fun readIdentifier(): String {
            skipWhitespace()
            val start = pos
            while (pos < src.length && isIdentPart(src[pos])) pos++
            return src.substring(start, pos)
        }

        fun parseConditional(): JsTypeNode {
            skipWhitespace()
            val start = pos
            val check = parseUnion()
            skipWhitespace()
            if (matchWord("extends")) {
                val extendsType = parseUnion(allowNullable = false)
                if (matchChar('?')) {
                    val trueType = parseConditional()
                    if (matchChar(':')) {
                        val falseType = parseConditional()
                        return JsTypeNode.Conditional(check, extendsType, trueType, falseType, rangeOf(start, pos))
                    }
                }
            }
            return check
        }

        private fun parseUnion(allowNullable: Boolean = true): JsTypeNode {
            skipWhitespace()
            val start = pos
            if (matchChar('|')) {
                // Leading pipe in TypeScript union type
            }
            val first = parseIntersection(allowNullable)
            val parts = mutableListOf(first)
            while (true) {
                skipWhitespace()
                if (peek() == '|' && peek(1) != '|') {
                    pos++
                    parts.add(parseIntersection(allowNullable))
                } else {
                    break
                }
            }
            if (parts.size == 1) return first
            val fullRange = rangeOf(start, pos)
            val nonNullParts = parts.filterNot { it is JsTypeNode.Primitive && it.name == "null" }
            if (parts.size == 2 && nonNullParts.size == 1) {
                return JsTypeNode.Nullable(nonNullParts[0], fullRange)
            }
            return JsTypeNode.Union(parts, fullRange)
        }

        private fun parseIntersection(allowNullable: Boolean = true): JsTypeNode {
            skipWhitespace()
            val start = pos
            if (matchChar('&')) {
                // Leading ampersand in TypeScript intersection type
            }
            val first = parseTypeOperator(allowNullable)
            val parts = mutableListOf(first)
            while (true) {
                skipWhitespace()
                if (peek() == '&' && peek(1) != '&') {
                    pos++
                    parts.add(parseTypeOperator(allowNullable))
                } else {
                    break
                }
            }
            return if (parts.size == 1) first else JsTypeNode.Intersection(parts, rangeOf(start, pos))
        }

        private fun parseTypeOperator(allowNullable: Boolean = true): JsTypeNode {
            skipWhitespace()
            val start = pos
            if (matchWord("keyof")) {
                val operand = parseTypeOperator(allowNullable)
                return JsTypeNode.KeyOf(operand, rangeOf(start, pos))
            }
            if (matchWord("typeof")) {
                skipWhitespace()
                val opStart = pos
                val name = readQualifiedName()
                if (name.isNotEmpty()) {
                    return JsTypeNode.TypeOf(name, rangeOf(start, pos))
                }
                return JsTypeNode.Unknown(src.substring(start, opStart), rangeOf(start, opStart))
            }
            if (matchWord("readonly")) {
                return parsePostfix(allowNullable)
            }
            return parsePostfix(allowNullable)
        }

        private fun parsePostfix(allowNullable: Boolean = true): JsTypeNode {
            skipWhitespace()
            val start = pos
            var node = parsePrimary()
            while (true) {
                skipWhitespace()
                if (peek() == '[' && peek(1) == ']') {
                    pos += 2
                    node = JsTypeNode.Array(node, rangeOf(start, pos))
                } else if (peek() == '[') {
                    pos++
                    val indexType = parseConditional()
                    matchChar(']')
                    node = JsTypeNode.IndexedAccess(node, indexType, rangeOf(start, pos))
                } else if (allowNullable && peek() == '?' && peek(1) != ':' && !looksLikeConditionalFollowup()) {
                    pos++
                    node = JsTypeNode.Nullable(node, rangeOf(start, pos))
                } else {
                    break
                }
            }
            return node
        }

        private fun looksLikeConditionalFollowup(): Boolean {
            // In a postfix position, '?' is nullable unless followed by an expression + ':'
            // Conditional types are already handled after 'extends'.
            return false
        }

        private fun parsePrimary(): JsTypeNode {
            skipWhitespace()
            val start = pos
            if (isEof()) return JsTypeNode.Unknown("", rangeOf(start, start))

            val ch = peek()
            if (ch == '(') {
                return parseParenOrFunction()
            }
            if (ch == '<') {
                val typeParams = parseTypeParamNames()
                skipWhitespace()
                if (peek() == '(') {
                    val fn = parseParenOrFunction()
                    if (fn is JsTypeNode.Function) {
                        return fn.copy(typeParameters = typeParams, range = rangeOf(start, pos))
                    }
                    return fn
                }
            }
            if (ch == '[') {
                return parseTuple()
            }
            if (ch == '{') {
                return parseObjectLiteral()
            }
            if (ch == '\'' || ch == '"') {
                return parseStringLiteral()
            }
            if (ch == '-' && peek(1).isDigit()) {
                return parseNumberLiteral()
            }
            if (ch.isDigit()) {
                return parseNumberLiteral()
            }
            if (isIdentStart(ch)) {
                val name = readQualifiedName()
                if (name == "true" || name == "false") {
                    return JsTypeNode.Literal(name, "boolean", rangeOf(start, pos))
                }
                val baseNode: JsTypeNode = if (name in PRIMITIVE_TYPES || name in BUILTIN_VALUE_TYPES) {
                    JsTypeNode.Primitive(name, rangeOf(start, pos))
                } else {
                    JsTypeNode.TypeRef(name, rangeOf(start, pos))
                }
                skipWhitespace()
                if (peek() == '<') {
                    val args = parseTypeArguments()
                    return JsTypeNode.Generic(baseNode, args, rangeOf(start, pos))
                }
                return baseNode
            }
            val rawStart = pos
            pos++
            return JsTypeNode.Unknown(src.substring(rawStart, pos), rangeOf(rawStart, pos))
        }

        private fun readQualifiedName(): String {
            skipWhitespace()
            val first = readIdentifier()
            if (first.isEmpty()) return ""
            val sb = StringBuilder(first)
            while (true) {
                val saved = pos
                skipWhitespace()
                if (peek() == '.' && isIdentStart(peek(1))) {
                    pos++
                    val part = readIdentifier()
                    sb.append('.').append(part)
                } else {
                    pos = saved
                    break
                }
            }
            return sb.toString()
        }

        private fun parseTypeParamNames(): List<String> {
            val names = mutableListOf<String>()
            if (!matchChar('<')) return names
            while (!isEof()) {
                skipWhitespace()
                if (matchChar('>')) break
                val name = readIdentifier()
                if (name.isNotEmpty()) names.add(name)
                // Skip optional constraint/default up to top-level ',' or '>'
                var depth = 0
                while (!isEof()) {
                    val c = peek()
                    if (depth == 0 && (c == ',' || c == '>')) break
                    when (c) {
                        '<', '(', '[', '{' -> depth++
                        '>', ')', ']', '}' -> if (depth > 0) depth--
                    }
                    pos++
                }
                matchChar(',')
            }
            return names
        }

        private fun parseTypeArguments(): List<JsTypeNode> {
            val args = mutableListOf<JsTypeNode>()
            if (!matchChar('<')) return args
            while (!isEof()) {
                skipWhitespace()
                if (matchChar('>')) break
                args.add(parseConditional())
                if (!matchChar(',')) {
                    matchChar('>')
                    break
                }
            }
            return args
        }

        private fun parseParenOrFunction(): JsTypeNode {
            skipWhitespace()
            val start = pos
            if (isFunctionTypeAhead()) {
                matchChar('(')
                val params = mutableListOf<JsTypeNode.Function.FunctionParam>()
                while (!isEof()) {
                    skipWhitespace()
                    if (matchChar(')')) break
                    val pStart = pos
                    val isRest = src.startsWith("...", pos)
                    if (isRest) pos += 3
                    skipWhitespace()
                    val nameStart = pos
                    val name = readIdentifier()
                    skipWhitespace()
                    val optional = matchChar('?')
                    val paramType = if (name.isNotEmpty() && matchChar(':')) {
                        parseConditional()
                    } else {
                        pos = nameStart
                        parseConditional()
                    }
                    val actualName = if (name.isNotEmpty() && pos != nameStart) name else null
                    params.add(
                        JsTypeNode.Function.FunctionParam(
                            name = actualName,
                            type = paramType,
                            optional = optional,
                            rest = isRest,
                            range = rangeOf(pStart, pos)
                        )
                    )
                    if (!matchChar(',')) {
                        matchChar(')')
                        break
                    }
                }
                skipWhitespace()
                if (src.startsWith("=>", pos)) {
                    pos += 2
                    val returnType = parseConditional()
                    return JsTypeNode.Function(params, returnType, emptyList(), rangeOf(start, pos))
                }
                return if (params.size == 1) params[0].type else JsTypeNode.Unknown(src.substring(start, pos), rangeOf(start, pos))
            }
            matchChar('(')
            val inner = parseConditional()
            matchChar(')')
            return inner
        }

        private fun isFunctionTypeAhead(): Boolean {
            var i = pos
            if (i >= src.length || src[i] != '(') return false
            var depth = 0
            while (i < src.length) {
                when (src[i]) {
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) {
                            var j = i + 1
                            while (j < src.length && src[j].isWhitespace()) j++
                            return j + 1 < src.length && src[j] == '=' && src[j + 1] == '>'
                        }
                    }
                }
                i++
            }
            return false
        }

        private fun parseTuple(): JsTypeNode {
            val start = pos
            matchChar('[')
            val elements = mutableListOf<JsTypeNode.Tuple.TupleElement>()
            while (!isEof()) {
                skipWhitespace()
                if (matchChar(']')) break
                val eStart = pos
                val isRest = src.startsWith("...", pos)
                if (isRest) pos += 3
                skipWhitespace()
                val saved = pos
                val labelCandidate = readIdentifier()
                skipWhitespace()
                val optLabel = matchChar('?')
                val label: String?
                val typeNode: JsTypeNode
                if (labelCandidate.isNotEmpty() && matchChar(':')) {
                    label = labelCandidate
                    typeNode = parseConditional()
                } else {
                    pos = saved
                    label = null
                    typeNode = parseConditional()
                }
                val optional = optLabel || (label == null && matchChar('?'))
                elements.add(JsTypeNode.Tuple.TupleElement(typeNode, label, optional, isRest, rangeOf(eStart, pos)))
                if (!matchChar(',')) {
                    matchChar(']')
                    break
                }
            }
            return JsTypeNode.Tuple(elements, rangeOf(start, pos))
        }

        private fun parseObjectLiteral(): JsTypeNode {
            val start = pos
            matchChar('{')
            val members = mutableListOf<JsTypeNode.ObjectLiteral.PropertySignature>()
            while (!isEof()) {
                skipWhitespace()
                if (matchChar('}')) break
                val mStart = pos
                val readonly = matchWord("readonly")
                skipWhitespace()
                val name = when (peek()) {
                    '\'', '"' -> parseStringLiteral().raw.trim('\'', '"')
                    else -> readIdentifier()
                }
                if (name.isEmpty()) {
                    pos++
                    continue
                }
                val optional = matchChar('?')
                val typeNode = if (matchChar(':')) {
                    parseConditional()
                } else {
                    JsTypeNode.Primitive("any", rangeOf(pos, pos))
                }
                members.add(
                    JsTypeNode.ObjectLiteral.PropertySignature(
                        name = name,
                        type = typeNode,
                        optional = optional,
                        readonly = readonly,
                        range = rangeOf(mStart, pos)
                    )
                )
                if (!matchChar(';') && !matchChar(',')) {
                    matchChar('}')
                    break
                }
            }
            return JsTypeNode.ObjectLiteral(members, rangeOf(start, pos))
        }

        private fun parseStringLiteral(): JsTypeNode.Literal {
            val start = pos
            val quote = src[pos++]
            while (pos < src.length) {
                val c = src[pos++]
                if (c == '\\' && pos < src.length) {
                    pos++
                } else if (c == quote) {
                    break
                }
            }
            return JsTypeNode.Literal(src.substring(start, pos), "string", rangeOf(start, pos))
        }

        private fun parseNumberLiteral(): JsTypeNode.Literal {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && (src[pos].isDigit() || src[pos] == '.' || src[pos] == '_')) pos++
            val isBigInt = if (peek() == 'n') {
                pos++
                true
            } else {
                false
            }
            val kind = if (isBigInt) "bigint" else "number"
            return JsTypeNode.Literal(src.substring(start, pos), kind, rangeOf(start, pos))
        }
    }
}
