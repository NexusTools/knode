package com.nexustools.knode.mail.imap

import com.nexustools.knode.mail.common.MailException

/**
 * RFC 3501 / RFC 9051 IMAP wire-frame reader (`{n}\r\n` and `{n+}\r\n` literals),
 * S-expression tokenizer, and sequence-set evaluator (`1:5,8:*`).
 */
object ImapTokenizer {
    data class WireFrame(
        val textSegments: List<String>,
        val literals: List<ByteArray>
    ) {
        val firstLine: String get() = textSegments.firstOrNull().orEmpty()
        val combinedText: String get() = textSegments.joinToString("")
    }

    sealed interface Token
    data class AtomToken(val value: String) : Token
    data class QuotedToken(val value: String) : Token
    data class LiteralToken(val bytes: ByteArray) : Token {
        fun asString(): String = bytes.decodeToString()
        override fun equals(other: Any?): Boolean = other is LiteralToken && bytes.contentEquals(other.bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
    }
    data object NilToken : Token
    data class ListToken(val items: List<Token>) : Token

    class WireReader(
        private val onSynchronizingLiteral: ((Int) -> Unit)? = null
    ) {
        private val lineBytes = mutableListOf<Byte>()
        private var literalRemaining = 0
        private var literalBuffer: ByteArray? = null
        private var literalPos = 0

        private val currentSegments = mutableListOf<String>()
        private val currentLiterals = mutableListOf<ByteArray>()
        private val completedFrames = ArrayDeque<WireFrame>()
        private val unparsedStash = mutableListOf<Byte>()

        fun feed(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): List<WireFrame> {
            val end = offset + length
            var i = offset
            while (i < end) {
                if (literalRemaining > 0) {
                    val buf = literalBuffer!!
                    val take = minOf(literalRemaining, end - i)
                    bytes.copyInto(buf, literalPos, i, i + take)
                    literalPos += take
                    literalRemaining -= take
                    i += take
                    if (literalRemaining == 0) {
                        currentLiterals.add(buf)
                        literalBuffer = null
                        literalPos = 0
                    }
                    continue
                }
                val b = bytes[i++]
                if (b == '\n'.code.toByte()) {
                    val len = if (lineBytes.isNotEmpty() && lineBytes.last() == '\r'.code.toByte()) lineBytes.size - 1 else lineBytes.size
                    val lineStr = ByteArray(len) { idx -> lineBytes[idx] }.decodeToString()
                    lineBytes.clear()

                    val litMatch = LITERAL_SUFFIX_REGEX.find(lineStr)
                    if (litMatch != null) {
                        val size = litMatch.groupValues[1].toIntOrNull()
                            ?: throw MailException("IMAP literal size overflow in '$lineStr'")
                        val nonSync = litMatch.groupValues[2] == "+"
                        currentSegments.add(lineStr.substring(0, litMatch.range.first))
                        if (size == 0) {
                            currentLiterals.add(ByteArray(0))
                        } else {
                            literalRemaining = size
                            literalBuffer = ByteArray(size)
                            literalPos = 0
                        }
                        if (!nonSync) {
                            onSynchronizingLiteral?.invoke(size)
                        }
                    } else {
                        currentSegments.add(lineStr)
                        completedFrames.addLast(WireFrame(currentSegments.toList(), currentLiterals.toList()))
                        currentSegments.clear()
                        currentLiterals.clear()
                    }
                } else {
                    lineBytes.add(b)
                }
            }
            if (completedFrames.isEmpty()) return emptyList()
            val out = completedFrames.toList()
            completedFrames.clear()
            return out
        }

        fun drainLeftoverBytes(): ByteArray {
            val out = mutableListOf<Byte>()
            while (completedFrames.isNotEmpty()) {
                val frame = completedFrames.removeFirst()
                for (b in frame.combinedText.encodeToByteArray()) out.add(b)
                out.add('\r'.code.toByte())
                out.add('\n'.code.toByte())
            }
            if (lineBytes.isNotEmpty()) {
                out.addAll(lineBytes)
                lineBytes.clear()
            }
            if (unparsedStash.isNotEmpty()) {
                out.addAll(unparsedStash)
                unparsedStash.clear()
            }
            return out.toByteArray()
        }

        fun reset() {
            lineBytes.clear()
            literalRemaining = 0
            literalBuffer = null
            literalPos = 0
            currentSegments.clear()
            currentLiterals.clear()
            completedFrames.clear()
            unparsedStash.clear()
        }
    }

    private val LITERAL_SUFFIX_REGEX = Regex("""\{(\d+)(\+?)\}$""")

    fun parseTokens(frame: WireFrame): List<Token> {
        var literalIdx = 0
        val segs = frame.textSegments
        val lits = frame.literals

        class Cursor {
            var segIdx = 0
            var charIdx = 0

            fun hasNext(): Boolean {
                while (segIdx < segs.size && charIdx >= segs[segIdx].length) {
                    if (segIdx < lits.size) return true
                    segIdx++
                    charIdx = 0
                }
                return segIdx < segs.size
            }

            fun isAtLiteralBoundary(): Boolean =
                segIdx < segs.size && charIdx >= segs[segIdx].length && segIdx < lits.size

            fun consumeLiteral(): ByteArray {
                val lit = lits[literalIdx++]
                segIdx++
                charIdx = 0
                return lit
            }

            fun peekChar(): Char? {
                while (segIdx < segs.size && charIdx >= segs[segIdx].length) {
                    if (segIdx < lits.size) return null
                    segIdx++
                    charIdx = 0
                }
                return if (segIdx < segs.size) segs[segIdx][charIdx] else null
            }

            fun nextChar(): Char {
                val ch = segs[segIdx][charIdx++]
                return ch
            }

            fun skipWs() {
                while (segIdx < segs.size) {
                    if (charIdx >= segs[segIdx].length) {
                        if (segIdx < lits.size) return
                        segIdx++
                        charIdx = 0
                        continue
                    }
                    if (segs[segIdx][charIdx] == ' ') {
                        charIdx++
                    } else {
                        return
                    }
                }
            }
        }

        val cursor = Cursor()

        fun parseList(stopChar: Char?): List<Token> {
            val out = mutableListOf<Token>()
            while (cursor.hasNext()) {
                cursor.skipWs()
                if (!cursor.hasNext()) break
                if (cursor.isAtLiteralBoundary()) {
                    out.add(LiteralToken(cursor.consumeLiteral()))
                    continue
                }
                val ch = cursor.peekChar() ?: continue
                if (stopChar != null && ch == stopChar) {
                    cursor.nextChar()
                    break
                }
                when (ch) {
                    '(' -> {
                        cursor.nextChar()
                        out.add(ListToken(parseList(')')))
                    }
                    '"' -> {
                        cursor.nextChar()
                        val sb = StringBuilder()
                        while (cursor.hasNext()) {
                            val c = cursor.peekChar() ?: break
                            cursor.nextChar()
                            if (c == '"') break
                            if (c == '\\' && cursor.peekChar() != null) {
                                sb.append(cursor.nextChar())
                            } else {
                                sb.append(c)
                            }
                        }
                        out.add(QuotedToken(sb.toString()))
                    }
                    else -> {
                        val sb = StringBuilder()
                        var bracketDepth = 0
                        while (cursor.hasNext()) {
                            val c = cursor.peekChar() ?: break
                            if (c == '[') bracketDepth++
                            else if (c == ']' && bracketDepth > 0) bracketDepth--
                            if ((c == ' ' || c == ')' || c == '(') && bracketDepth == 0) break
                            cursor.nextChar()
                            sb.append(c)
                        }
                        val atom = sb.toString()
                        if (atom.equals("NIL", ignoreCase = true)) {
                            out.add(NilToken)
                        } else if (atom.isNotEmpty()) {
                            out.add(AtomToken(atom))
                        }
                    }
                }
            }
            return out
        }

        return parseList(null)
    }

    fun tokenAsString(token: Token?): String? = when (token) {
        is AtomToken -> token.value
        is QuotedToken -> token.value
        is LiteralToken -> token.asString()
        else -> null
    }

    fun tokenAsBytes(token: Token?): ByteArray? = when (token) {
        is LiteralToken -> token.bytes
        is QuotedToken -> token.value.encodeToByteArray()
        is AtomToken -> token.value.encodeToByteArray()
        else -> null
    }

    fun parseSequenceSet(spec: String, maxValue: Int): List<Int> {
        if (maxValue <= 0) return emptyList()
        val result = linkedSetOf<Int>()
        for (part in spec.split(',')) {
            val clean = part.trim()
            if (clean.isEmpty()) continue
            val colon = clean.indexOf(':')
            if (colon < 0) {
                val v = if (clean == "*") maxValue else clean.toIntOrNull() ?: continue
                if (v in 1..maxValue) result.add(v)
            } else {
                val aStr = clean.substring(0, colon)
                val bStr = clean.substring(colon + 1)
                val a = if (aStr == "*") maxValue else aStr.toIntOrNull() ?: continue
                val b = if (bStr == "*") maxValue else bStr.toIntOrNull() ?: continue
                val lo = minOf(a, b).coerceAtLeast(1)
                val hi = maxOf(a, b).coerceAtMost(maxValue)
                for (n in lo..hi) result.add(n)
            }
        }
        return result.sorted()
    }

    fun matchesUidSet(uid: Long, spec: String, maxUid: Long): Boolean {
        for (part in spec.split(',')) {
            val clean = part.trim()
            if (clean.isEmpty()) continue
            val colon = clean.indexOf(':')
            if (colon < 0) {
                val v = if (clean == "*") maxUid else clean.toLongOrNull() ?: continue
                if (uid == v) return true
            } else {
                val aStr = clean.substring(0, colon)
                val bStr = clean.substring(colon + 1)
                val a = if (aStr == "*") maxUid else aStr.toLongOrNull() ?: continue
                val b = if (bStr == "*") maxUid else bStr.toLongOrNull() ?: continue
                val lo = minOf(a, b)
                val hi = maxOf(a, b)
                if (uid in lo..hi) return true
            }
        }
        return false
    }

    fun quoteString(value: String): String {
        val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
        return "\"$escaped\""
    }
}
