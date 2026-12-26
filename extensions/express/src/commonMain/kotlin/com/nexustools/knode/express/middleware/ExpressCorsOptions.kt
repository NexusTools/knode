package com.nexustools.knode.express.middleware

/**
 * Configuration options for [ExpressCorsMiddleware].
 */
data class ExpressCorsOptions(
    val origin: String = "*",
    val methods: List<String> = listOf("GET", "HEAD", "PUT", "PATCH", "POST", "DELETE"),
    val allowedHeaders: List<String> = emptyList(),
    val exposedHeaders: List<String> = emptyList(),
    val credentials: Boolean = false,
    val maxAgeSeconds: Int? = null,
)
