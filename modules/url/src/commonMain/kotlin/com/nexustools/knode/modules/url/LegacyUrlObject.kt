package com.nexustools.knode.modules.url

/**
 * Legacy Node.js `url.parse` / `url.format` data model.
 */
data class LegacyUrlObject(
    val protocol: String? = null,
    val slashes: Boolean? = null,
    val auth: String? = null,
    val host: String? = null,
    val port: String? = null,
    val hostname: String? = null,
    val hash: String? = null,
    val search: String? = null,
    val query: Any? = null,
    val pathname: String? = null,
    val path: String? = null,
    val href: String? = null
)
