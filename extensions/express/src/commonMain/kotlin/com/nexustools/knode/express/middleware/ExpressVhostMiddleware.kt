package com.nexustools.knode.express.middleware

import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse

/**
 * Virtual-host dispatch middleware supporting exact hostnames, wildcard `*.example.com`,
 * and regex patterns with capture groups attached to `req.locals["vhost"]`.
 */
class ExpressVhostMiddleware(
    private val hostPattern: String? = null,
    private val hostRegex: Regex? = null,
    private val handler: ExpressMiddleware,
) : ExpressMiddleware {
    constructor(host: String, handler: ExpressMiddleware) : this(
        hostPattern = host,
        hostRegex = null,
        handler = handler,
    )

    constructor(regex: Regex, handler: ExpressMiddleware) : this(
        hostPattern = null,
        hostRegex = regex,
        handler = handler,
    )

    override suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext) {
        val rawHost = req.get("host") ?: req.hostname
        val hostname = rawHost.substringBefore(':').lowercase()

        val captures = matchHost(hostname)
        if (captures == null) {
            next(null)
            return
        }

        req.locals["vhost"] = captures
        handler.handle(req, res, next)
    }

    private fun matchHost(hostname: String): List<String>? {
        hostRegex?.let { regex ->
            val match = regex.matchEntire(hostname) ?: return null
            return match.groupValues.drop(1)
        }

        val pattern = hostPattern?.lowercase() ?: return null
        if (pattern.startsWith("*.")) {
            val suffix = pattern.removePrefix("*.")
            if (hostname.endsWith(".$suffix") && hostname.length > suffix.length + 1) {
                val subdomain = hostname.removeSuffix(".$suffix")
                return listOf(subdomain)
            }
            return null
        }

        return if (hostname == pattern) emptyList() else null
    }
}
