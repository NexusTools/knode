package com.nexustools.knode.express.middleware

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Parses RFC 6265 `Cookie` headers into [ExpressRequest.cookies] and verifies
 * optional HMAC-SHA256 signed cookies (`s:<value>.<signature>`) into [ExpressRequest.signedCookies].
 */
@OptIn(ExperimentalEncodingApi::class)
class ExpressCookieMiddleware(
    private val secret: String? = null,
) : ExpressMiddleware {
    override suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext) {
        val header = req.get("cookie")
        val cookies = LinkedHashMap<String, String>()
        val signedCookies = LinkedHashMap<String, String>()

        if (!header.isNullOrBlank()) {
            for (part in header.split(';')) {
                val trimmed = part.trim()
                val eqIndex = trimmed.indexOf('=')
                if (eqIndex <= 0) continue
                val name = trimmed.substring(0, eqIndex).trim()
                var value = trimmed.substring(eqIndex + 1).trim()
                if (value.length >= 2 && value.startsWith('"') && value.endsWith('"')) {
                    value = value.substring(1, value.length - 1)
                }

                if (secret != null && value.startsWith("s:")) {
                    val unsigned = unsign(value.removePrefix("s:"), secret)
                    if (unsigned != null) {
                        signedCookies[name] = unsigned
                    } else {
                        cookies[name] = value
                    }
                } else {
                    cookies[name] = value
                }
            }
        }

        req.cookies.clear()
        req.cookies.putAll(cookies)
        req.signedCookies.clear()
        req.signedCookies.putAll(signedCookies)
        next(null)
    }

    companion object {
        /**
         * Signs a cookie value with HMAC-SHA256 using [secret] and returns `s:<value>.<sig>`.
         */
        fun sign(value: String, secret: String): String {
            val sigBytes = KNodeCrypto.createHmac("sha256", KNodeBuffer.from(secret, KNodeBufferEncoding.UTF8))
                .update(KNodeBuffer.from(value, KNodeBufferEncoding.UTF8))
                .digest()
                .toByteArray()
            val sig = Base64.encode(sigBytes).trimEnd('=')
            return "s:$value.$sig"
        }

        /**
         * Verifies a signed cookie payload `<value>.<sig>` and returns `<value>` if valid, or `null`.
         */
        fun unsign(signedValue: String, secret: String): String? {
            val dotIndex = signedValue.lastIndexOf('.')
            if (dotIndex <= 0) return null
            val rawValue = signedValue.substring(0, dotIndex)
            val expected = sign(rawValue, secret).removePrefix("s:")
            return if (constantTimeEquals(signedValue, expected)) rawValue else null
        }

        private fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var diff = 0
            for (i in a.indices) {
                diff = diff or (a[i].code xor b[i].code)
            }
            return diff == 0
        }
    }
}
