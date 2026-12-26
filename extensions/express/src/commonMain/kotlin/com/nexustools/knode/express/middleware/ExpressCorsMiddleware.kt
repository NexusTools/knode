package com.nexustools.knode.express.middleware

import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse

/**
 * Applies CORS response headers and responds to `OPTIONS` preflight requests with `204 No Content`.
 */
class ExpressCorsMiddleware(
    private val options: ExpressCorsOptions = ExpressCorsOptions(),
) : ExpressMiddleware {
    override suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext) {
        res.set("Access-Control-Allow-Origin", options.origin)
        if (options.credentials) {
            res.set("Access-Control-Allow-Credentials", "true")
        }
        if (options.exposedHeaders.isNotEmpty()) {
            res.set("Access-Control-Expose-Headers", options.exposedHeaders.joinToString(", "))
        }

        if (req.method == "OPTIONS") {
            if (options.methods.isNotEmpty()) {
                res.set("Access-Control-Allow-Methods", options.methods.joinToString(", "))
            }
            val allowHeaders = if (options.allowedHeaders.isNotEmpty()) {
                options.allowedHeaders.joinToString(", ")
            } else {
                req.get("access-control-request-headers")
            }
            if (!allowHeaders.isNullOrBlank()) {
                res.set("Access-Control-Allow-Headers", allowHeaders)
            }
            if (options.maxAgeSeconds != null) {
                res.set("Access-Control-Max-Age", options.maxAgeSeconds.toString())
            }
            res.status(204).send("")
            return
        }

        next(null)
    }
}
