package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeUtilInspectOptions

/**
 * Browser `node:util` implementation delegating `TextEncoder`/`TextDecoder` 1:1 to [WebUtilTextCodec].
 */
class WebUtilModule : KNodeUtilModule {
    override fun format(format: String, vararg args: Any?): String {
        val sb = StringBuilder()
        var argIdx = 0
        var i = 0
        while (i < format.length) {
            val ch = format[i]
            if (ch == '%' && i + 1 < format.length) {
                val spec = format[i + 1]
                when (spec) {
                    '%' -> { sb.append('%'); i += 2; continue }
                    's' -> if (argIdx < args.size) { sb.append(args[argIdx++]); i += 2; continue }
                    'd', 'i' -> if (argIdx < args.size) {
                        val v = args[argIdx++]
                        sb.append((v as? Number)?.toLong()?.toString() ?: v.toString())
                        i += 2; continue
                    }
                    'f' -> if (argIdx < args.size) {
                        val v = args[argIdx++]
                        sb.append((v as? Number)?.toDouble()?.toString() ?: v.toString())
                        i += 2; continue
                    }
                    'j', 'o', 'O' -> if (argIdx < args.size) {
                        sb.append(inspect(args[argIdx++]))
                        i += 2; continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        while (argIdx < args.size) {
            sb.append(' ').append(inspect(args[argIdx++]))
        }
        return sb.toString()
    }

    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String =
        inspectInternal(value, depth = options.depth ?: Int.MAX_VALUE, options = options)

    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean = deepEquals(val1, val2)

    override fun getSystemErrorName(err: Int): String =
        systemErrors[err]?.first ?: "ERR_$err"

    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> = systemErrors

    override fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): KNodeTextDecoder =
        WebUtilTextCodec.createTextDecoder(label, fatal, ignoreBOM)

    override fun createTextEncoder(): KNodeTextEncoder =
        WebUtilTextCodec.createTextEncoder()

    override fun stripVTControlCharacters(str: String): String =
        str.replace(ANSI_VT_REGEX, "")

    private fun inspectInternal(value: Any?, depth: Int, options: KNodeUtilInspectOptions): String = when (value) {
        null -> "null"
        is String -> {
            val clipped = if (value.length > options.maxStringLength) {
                value.substring(0, options.maxStringLength) + "... ${value.length - options.maxStringLength} more characters"
            } else {
                value
            }
            "'$clipped'"
        }
        is KNodeBuffer -> "<Buffer ${value.toString(KNodeBufferEncoding.HEX)}>"
        is List<*> -> {
            if (depth < 0) "[Array]" else {
                val items = value.take(options.maxArrayLength).joinToString(", ") { inspectInternal(it, depth - 1, options) }
                "[ $items ]"
            }
        }
        is Map<*, *> -> {
            if (depth < 0) "[Object]" else {
                val entries = if (options.sorted) value.entries.sortedBy { it.key.toString() } else value.entries.toList()
                val body = entries.joinToString(", ") { "${it.key}: ${inspectInternal(it.value, depth - 1, options)}" }
                "{ $body }"
            }
        }
        else -> value.toString()
    }

    private fun deepEquals(a: Any?, b: Any?): Boolean {
        if (a === b) return true
        if (a == null || b == null) return false
        if (a is KNodeBuffer && b is KNodeBuffer) return a == b
        if (a is ByteArray && b is ByteArray) return a.contentEquals(b)
        if (a is List<*> && b is List<*>) {
            if (a.size != b.size) return false
            for (i in a.indices) if (!deepEquals(a[i], b[i])) return false
            return true
        }
        if (a is Map<*, *> && b is Map<*, *>) {
            if (a.size != b.size) return false
            for ((k, v) in a) {
                if (!b.containsKey(k) || !deepEquals(v, b[k])) return false
            }
            return true
        }
        return a == b
    }

    private companion object {
        val ANSI_VT_REGEX = Regex("[\u001B\u009B]\\[[()#;?]*(?:[0-9]{1,4}(?:;[0-9]{0,4})*)?[0-9A-ORZcf-nqry=><~]")

        val systemErrors: Map<Int, Pair<String, String>> = mapOf(
            -1 to ("EPERM" to "operation not permitted"),
            -2 to ("ENOENT" to "no such file or directory"),
            -5 to ("EIO" to "i/o error"),
            -9 to ("EBADF" to "bad file descriptor"),
            -13 to ("EACCES" to "permission denied"),
            -16 to ("EBUSY" to "resource busy or locked"),
            -17 to ("EEXIST" to "file already exists"),
            -20 to ("ENOTDIR" to "not a directory"),
            -21 to ("EISDIR" to "illegal operation on a directory"),
            -22 to ("EINVAL" to "invalid argument"),
            -110 to ("ETIMEDOUT" to "connection timed out"),
            -111 to ("ECONNREFUSED" to "connection refused")
        )
    }
}
