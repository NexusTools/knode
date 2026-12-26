package com.nexustools.knode.express.middleware

/**
 * Configuration options for [ExpressStaticMiddleware].
 */
data class ExpressStaticOptions(
    val index: List<String> = listOf("index.html"),
    val dotfiles: String = "ignore",
    val etag: Boolean = true,
    val lastModified: Boolean = true,
    val maxAgeMs: Long = 0L,
    val fallthrough: Boolean = true,
)
