package com.nexustools.knode.express

import com.nexustools.knode.express.middleware.ExpressBodyOptions
import com.nexustools.knode.express.middleware.ExpressCompressionMiddleware
import com.nexustools.knode.express.middleware.ExpressCompressionOptions
import com.nexustools.knode.express.middleware.ExpressCookieMiddleware
import com.nexustools.knode.express.middleware.ExpressCorsMiddleware
import com.nexustools.knode.express.middleware.ExpressCorsOptions
import com.nexustools.knode.express.middleware.ExpressJsonMiddleware
import com.nexustools.knode.express.middleware.ExpressRawMiddleware
import com.nexustools.knode.express.middleware.ExpressStaticMiddleware
import com.nexustools.knode.express.middleware.ExpressStaticOptions
import com.nexustools.knode.express.middleware.ExpressTextMiddleware
import com.nexustools.knode.express.middleware.ExpressUrlEncodedMiddleware
import com.nexustools.knode.express.middleware.ExpressVhostMiddleware

/**
 * Factory entry point for `:extensions:express`.
 */
object Express {
    fun application(): ExpressApplication = ExpressApplication()

    fun router(caseSensitive: Boolean = false, strict: Boolean = false): ExpressRouter =
        ExpressRouter(caseSensitive = caseSensitive, strict = strict)

    fun json(
        options: ExpressBodyOptions = ExpressBodyOptions(contentType = "application/json"),
    ): ExpressJsonMiddleware = ExpressJsonMiddleware(options)

    fun urlencoded(
        options: ExpressBodyOptions = ExpressBodyOptions(contentType = "application/x-www-form-urlencoded"),
    ): ExpressUrlEncodedMiddleware = ExpressUrlEncodedMiddleware(options)

    fun text(
        options: ExpressBodyOptions = ExpressBodyOptions(contentType = "text/plain"),
    ): ExpressTextMiddleware = ExpressTextMiddleware(options)

    fun raw(
        options: ExpressBodyOptions = ExpressBodyOptions(contentType = "application/octet-stream"),
    ): ExpressRawMiddleware = ExpressRawMiddleware(options)

    fun static(
        rootDir: String,
        options: ExpressStaticOptions = ExpressStaticOptions(),
    ): ExpressStaticMiddleware = ExpressStaticMiddleware(rootDir, options)

    fun cookies(secret: String? = null): ExpressCookieMiddleware =
        ExpressCookieMiddleware(secret)

    fun cors(options: ExpressCorsOptions = ExpressCorsOptions()): ExpressCorsMiddleware =
        ExpressCorsMiddleware(options)

    fun compression(
        options: ExpressCompressionOptions = ExpressCompressionOptions(),
    ): ExpressCompressionMiddleware = ExpressCompressionMiddleware(options)

    fun vhost(host: String, handler: ExpressMiddleware): ExpressVhostMiddleware =
        ExpressVhostMiddleware(host, handler)

    fun vhost(regex: Regex, handler: ExpressMiddleware): ExpressVhostMiddleware =
        ExpressVhostMiddleware(regex, handler)
}
