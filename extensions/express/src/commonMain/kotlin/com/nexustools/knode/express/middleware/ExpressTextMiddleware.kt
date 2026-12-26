package com.nexustools.knode.express.middleware

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.express.ExpressException
import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse
import com.nexustools.knode.modules.zlib.KNodeZlib

/**
 * Reads incoming text request bodies as UTF-8 strings into [ExpressRequest.body].
 */
class ExpressTextMiddleware(
    private val options: ExpressBodyOptions = ExpressBodyOptions(contentType = "text/plain"),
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
        req.body = payloadBytes.toByteArray().decodeToString()
        next(null)
    }
}
