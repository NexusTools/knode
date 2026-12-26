package com.nexustools.knode.express.middleware

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.express.ExpressException
import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse
import com.nexustools.knode.modules.zlib.KNodeZlib

/**
 * Parses `application/x-www-form-urlencoded` request bodies into a `Map<String, Any?>`.
 */
class ExpressUrlEncodedMiddleware(
    private val options: ExpressBodyOptions = ExpressBodyOptions(
        contentType = "application/x-www-form-urlencoded",
    ),
) : ExpressMiddleware {
    override suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext) {
        val contentType = req.get("content-type")?.lowercase() ?: ""
        if (!contentType.contains(options.contentType.lowercase())) {
            next(null)
            return
        }

        val rawBytes = req.rawBody ?: req.readBodyBytes()
        if (rawBytes.length.toLong() > options.limitBytes) {
            throw ExpressException(
                message = "Request body exceeds limit of ${options.limitBytes} bytes",
                statusCode = 413,
            )
        }

        val encoding = req.get("content-encoding")?.lowercase()?.trim()
        val payloadBytes = when {
            encoding.isNullOrEmpty() || encoding == "identity" -> rawBytes
            !options.inflate -> throw ExpressException(
                message = "Content encoding '$encoding' is not enabled",
                statusCode = 415,
            )
            encoding == "gzip" -> KNodeZlib.gunzipSync(rawBytes)
            encoding == "deflate" -> KNodeZlib.inflateSync(rawBytes)
            else -> throw ExpressException(
                message = "Unsupported content encoding '$encoding'",
                statusCode = 415,
            )
        }

        req.rawBody = payloadBytes
        req.body = parseFormUrlEncoded(payloadBytes.toByteArray().decodeToString())
        next(null)
    }

    private fun parseFormUrlEncoded(input: String): Map<String, Any?> {
        if (input.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, Any?>()
        for (pair in input.split('&')) {
            if (pair.isEmpty()) continue
            val eqIndex = pair.indexOf('=')
            val key = decodeComponent(if (eqIndex >= 0) pair.substring(0, eqIndex) else pair)
            val value = if (eqIndex >= 0) decodeComponent(pair.substring(eqIndex + 1)) else ""
            val existing = result[key]
            when (existing) {
                null -> result[key] = value
                is MutableList<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    (existing as MutableList<String>).add(value)
                }
                else -> result[key] = mutableListOf(existing.toString(), value)
            }
        }
        return result
    }

    private fun decodeComponent(raw: String): String {
        val replaced = raw.replace('+', ' ')
        val out = StringBuilder(replaced.length)
        var i = 0
        while (i < replaced.length) {
            val ch = replaced[i]
            if (ch == '%' && i + 2 < replaced.length) {
                val hex = replaced.substring(i + 1, i + 3)
                val code = hex.toIntOrNull(16)
                if (code != null) {
                    out.append(code.toChar())
                    i += 3
                    continue
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }
}
