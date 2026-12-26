package com.nexustools.knode.express.middleware

/**
 * Configuration options for RFC 6265 cookies and Set-Cookie headers.
 */
data class ExpressCookieOptions(
    val maxAgeMs: Long? = null,
    val domain: String? = null,
    val path: String = "/",
    val httpOnly: Boolean = false,
    val secure: Boolean = false,
    val sameSite: String? = null,
    val signed: Boolean = false,
)
