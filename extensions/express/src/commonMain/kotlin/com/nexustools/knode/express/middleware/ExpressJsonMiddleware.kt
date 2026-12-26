package com.nexustools.knode.express.middleware

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.express.ExpressException
import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse
import com.nexustools.knode.js.JSON
import com.nexustools.knode.modules.zlib.KNodeZlib

/**
 * Parses incoming JSON request bodies into [ExpressRequest.body].
 */
class ExpressJsonMiddleware(
    private val options: ExpressBodyOptions = ExpressBodyOptions(contentType = "application/json"),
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

        val payloadBytes = inflateIfNeeded(rawBytes, req.get("content-encoding"), options.inflate)
        val text = payloadBytes.toByteArray().decodeToString()
        if (text.isBlank()) {
            req.body = emptyMap<String, Any?>()
            next(null)
            return
        }

        if (options.strict) {
            val trimmed = text.trimStart()
            if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) {
                throw ExpressException(
                    message = "Strict JSON parsing requires an object or array root",
                    statusCode = 400,
                )
            }
        }

        req.rawBody = payloadBytes
        req.body = try {
            JSON.parse(text)
        } catch (t: Throwable) {
            throw ExpressException(
                message = "Invalid JSON body: ${t.message}",
                statusCode = 400,
                cause = t,
            )
        }
        next(null)
    }

    private fun inflateIfNeeded(bytes: KNodeBuffer, contentEncoding: String?, inflate: Boolean): KNodeBuffer {
        val encoding = contentEncoding?.lowercase()?.trim() ?: return bytes
        if (encoding.isEmpty() || encoding == "identity") return bytes
        if (!inflate) {
            throw ExpressException(
                message = "Content encoding '$encoding' is not enabled",
                statusCode = 415,
            )
        }
        return when (encoding) {
            "gzip" -> KNodeZlib.gunzipSync(bytes)
            "deflate" -> KNodeZlib.inflateSync(bytes)
            else -> throw ExpressException(
                message = "Unsupported content encoding '$encoding'",
                statusCode = 415,
            )
        }
    }
}
