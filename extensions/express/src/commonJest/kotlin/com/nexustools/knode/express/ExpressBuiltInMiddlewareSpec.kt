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
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
class ExpressBuiltInMiddlewareSpec {
    val suite = jestSuite("Express built-in middleware") {
        beforeEach {
            ensureExpressTestRuntime()
        }
        it("signs and verifies HMAC-SHA256 cookies") {
            val secret = "super-secret-key"
            val signed = ExpressCookieMiddleware.sign("value-123", secret)
            expect(signed.startsWith("s:value-123.")).toBe(true)

            val payload = signed.removePrefix("s:")
            expect(ExpressCookieMiddleware.unsign(payload, secret)).toBe("value-123")
            expect(ExpressCookieMiddleware.unsign(payload, "wrong-secret")).toBeNull()
            expect(ExpressCookieMiddleware.unsign("tampered.sig", secret)).toBeNull()
        }

        it("instantiates body parser middleware with typed options") {
            val json = ExpressJsonMiddleware(ExpressBodyOptions(limitBytes = 4096L, inflate = true, strict = true))
            val urlencoded = ExpressUrlEncodedMiddleware(ExpressBodyOptions(limitBytes = 4096L, contentType = "application/x-www-form-urlencoded"))
            val text = ExpressTextMiddleware(ExpressBodyOptions(limitBytes = 4096L, contentType = "text/plain"))
            val raw = ExpressRawMiddleware(ExpressBodyOptions(limitBytes = 4096L, contentType = "application/octet-stream"))
            expect(json).toBeDefined()
            expect(urlencoded).toBeDefined()
            expect(text).toBeDefined()
            expect(raw).toBeDefined()
        }

        it("instantiates cors, compression, cookie, vhost, and static middleware") {
            val cors = ExpressCorsMiddleware(
                ExpressCorsOptions(
                    origin = "https://example.com",
                    methods = listOf("GET", "POST"),
                    allowedHeaders = listOf("Content-Type"),
                    exposedHeaders = listOf("X-Request-Id"),
                    credentials = true,
                    maxAgeSeconds = 600,
                ),
            )
            val compression = ExpressCompressionMiddleware(ExpressCompressionOptions(thresholdBytes = 256, level = 6))
            val cookie = ExpressCookieMiddleware(secret = "secret")
            val exactVhost = ExpressVhostMiddleware("api.example.com", cors)
            val wildcardVhost = ExpressVhostMiddleware("*.example.com", cors)
            val regexVhost = ExpressVhostMiddleware(Regex("^([a-z]+)\\.example\\.com$"), cors)
            val staticMw = ExpressStaticMiddleware(".", ExpressStaticOptions(etag = true, lastModified = true, fallthrough = true))

            expect(cors).toBeDefined()
            expect(compression).toBeDefined()
            expect(cookie).toBeDefined()
            expect(exactVhost).toBeDefined()
            expect(wildcardVhost).toBeDefined()
            expect(regexVhost).toBeDefined()
            expect(staticMw).toBeDefined()
        }
    }
}
