package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlSearchParams
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Mutable WHATWG `URLSearchParams` implementation supporting `application/x-www-form-urlencoded`
 * serialization, UTF-8 percent encoding, stable sorting, and live synchronization with [URL].
 */
class URLSearchParams() : KNodeUrlSearchParams {
    private val lock = KNodePlatformLock()
    private val pairs = mutableListOf<Pair<String, String>>()
    internal var changeListener: (() -> Unit)? = null

    constructor(init: String) : this() {
        parseInto(init)
    }

    constructor(init: List<Pair<String, String>>) : this() {
        for ((k, v) in init) {
            pairs.add(k to v)
        }
    }

    constructor(init: Map<String, String>) : this() {
        for ((k, v) in init) {
            pairs.add(k to v)
        }
    }

    override val size: Int
        get() = lock.withLock { pairs.size }

    override fun append(name: String, value: String) {
        lock.withLock {
            pairs.add(name to value)
        }
        notifyChanged()
    }

    override fun delete(name: String, value: String?) {
        val modified = lock.withLock {
            val iter = pairs.iterator()
            var removed = false
            while (iter.hasNext()) {
                val (k, v) = iter.next()
                if (k == name && (value == null || v == value)) {
                    iter.remove()
                    removed = true
                }
            }
            removed
        }
        if (modified) notifyChanged()
    }

    override fun get(name: String): String? = lock.withLock {
        for ((k, v) in pairs) {
            if (k == name) return@withLock v
        }
        null
    }

    override fun getAll(name: String): List<String> = lock.withLock {
        pairs.filter { it.first == name }.map { it.second }
    }

    override fun has(name: String, value: String?): Boolean = lock.withLock {
        pairs.any { (k, v) -> k == name && (value == null || v == value) }
    }

    override fun set(name: String, value: String) {
        lock.withLock {
            var replaced = false
            val iter = pairs.listIterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.first == name) {
                    if (!replaced) {
                        iter.set(name to value)
                        replaced = true
                    } else {
                        iter.remove()
                    }
                }
            }
            if (!replaced) {
                pairs.add(name to value)
            }
        }
        notifyChanged()
    }

    override fun sort() {
        lock.withLock {
            val sorted = pairs.sortedWith { a, b -> compareUtf16CodeUnits(a.first, b.first) }
            pairs.clear()
            pairs.addAll(sorted)
        }
        notifyChanged()
    }

    override fun entries(): List<Pair<String, String>> = lock.withLock { pairs.toList() }

    override fun keys(): List<String> = lock.withLock { pairs.map { it.first } }

    override fun values(): List<String> = lock.withLock { pairs.map { it.second } }

    fun forEach(action: (value: String, name: String, params: URLSearchParams) -> Unit) {
        for ((name, value) in entries()) {
            action(value, name, this)
        }
    }

    internal fun resetFromQuery(queryWithOrWithoutQuestion: String) {
        lock.withLock {
            pairs.clear()
            parseInto(queryWithOrWithoutQuestion)
        }
    }

    override fun toString(): String = lock.withLock {
        if (pairs.isEmpty()) return@withLock ""
        pairs.joinToString("&") { (k, v) ->
            "${encodeFormComponent(k)}=${encodeFormComponent(v)}"
        }
    }

    private fun parseInto(rawInput: String) {
        val trimmed = if (rawInput.startsWith("?")) rawInput.substring(1) else rawInput
        if (trimmed.isEmpty()) return
        for (sequence in trimmed.split("&")) {
            if (sequence.isEmpty()) continue
            val eqIdx = sequence.indexOf('=')
            val rawName: String
            val rawVal: String
            if (eqIdx >= 0) {
                rawName = sequence.substring(0, eqIdx)
                rawVal = sequence.substring(eqIdx + 1)
            } else {
                rawName = sequence
                rawVal = ""
            }
            pairs.add(decodeFormComponent(rawName) to decodeFormComponent(rawVal))
        }
    }

    private fun notifyChanged() {
        changeListener?.invoke()
    }

    private fun compareUtf16CodeUnits(a: String, b: String): Int {
        val len = minOf(a.length, b.length)
        for (i in 0 until len) {
            val diff = a[i].code - b[i].code
            if (diff != 0) return diff
        }
        return a.length - b.length
    }

    internal companion object {
        private const val HEX_UPPER = "0123456789ABCDEF"

        fun encodeFormComponent(str: String): String {
            if (str.isEmpty()) return ""
            val bytes = str.encodeToByteArray()
            val sb = StringBuilder(bytes.size)
            for (b in bytes) {
                val c = b.toInt() and 0xFF
                when {
                    c == 0x20 -> sb.append('+')
                    c == 0x2A || c == 0x2D || c == 0x2E || c == 0x5F ||
                        (c in 0x30..0x39) || (c in 0x41..0x5A) || (c in 0x61..0x7A) -> sb.append(c.toChar())
                    else -> {
                        sb.append('%')
                        sb.append(HEX_UPPER[c ushr 4])
                        sb.append(HEX_UPPER[c and 0x0F])
                    }
                }
            }
            return sb.toString()
        }

        fun decodeFormComponent(str: String): String {
            if (str.isEmpty()) return ""
            val out = ArrayList<Byte>(str.length)
            var i = 0
            while (i < str.length) {
                val ch = str[i]
                if (ch == '+') {
                    out.add(' '.code.toByte())
                    i++
                    continue
                }
                if (ch == '%' && i + 2 < str.length) {
                    val hi = hexDigit(str[i + 1])
                    val lo = hexDigit(str[i + 2])
                    if (hi >= 0 && lo >= 0) {
                        out.add(((hi shl 4) or lo).toByte())
                        i += 3
                        continue
                    }
                }
                if (ch.code <= 0x7F) {
                    out.add(ch.code.toByte())
                    i++
                } else {
                    val unitLen = if (ch.isHighSurrogate() && i + 1 < str.length && str[i + 1].isLowSurrogate()) 2 else 1
                    val bytes = str.substring(i, i + unitLen).encodeToByteArray()
                    for (b in bytes) out.add(b)
                    i += unitLen
                }
            }
            return out.toByteArray().decodeToString()
        }

        private fun hexDigit(ch: Char): Int = when (ch) {
            in '0'..'9' -> ch - '0'
            in 'a'..'f' -> ch - 'a' + 10
            in 'A'..'F' -> ch - 'A' + 10
            else -> -1
        }
    }
}
