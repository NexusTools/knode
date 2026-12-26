package com.nexustools.knode.express.middleware

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse
import com.nexustools.knode.modules.zlib.KNodeZlib

/**
 * Compresses response payloads with `gzip` or `deflate` via `knode:modules:zlib`,
 * respecting the client's `Accept-Encoding` header and [ExpressCompressionOptions.thresholdBytes].
 */
class ExpressCompressionMiddleware(
    private val options: ExpressCompressionOptions = ExpressCompressionOptions(),
) : ExpressMiddleware {
    override suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext) {
        val acceptEncoding = req.get("accept-encoding")?.lowercase() ?: ""
        val selectedEncoding = when {
            acceptEncoding.contains("gzip") -> "gzip"
            acceptEncoding.contains("deflate") -> "deflate"
            else -> null
        }

        if (selectedEncoding != null) {
            res.set("Vary", "Accept-Encoding")
            res.locals["compressionEncoding"] = selectedEncoding
            res.locals["compressionThresholdBytes"] = options.thresholdBytes
            res.compressionHandler = { body ->
                if (body.length >= options.thresholdBytes) {
                    selectedEncoding to compress(body, selectedEncoding)
                } else {
                    null
                }
            }
        }

        next(null)
    }

    /**
     * Compresses [body] using [encoding] (`gzip` or `deflate`) if it meets
     * [ExpressCompressionOptions.thresholdBytes].
     */
    fun compress(body: KNodeBuffer, encoding: String): KNodeBuffer {
        if (body.length < options.thresholdBytes) {
            return body
        }
        return when (encoding) {
            "gzip" -> KNodeZlib.gzipSync(body)
            "deflate" -> KNodeZlib.deflateSync(body)
            else -> body
        }
    }
}
