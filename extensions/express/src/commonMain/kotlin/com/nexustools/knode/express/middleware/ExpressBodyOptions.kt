package com.nexustools.knode.express.middleware

/**
 * Configuration options for Express body-parsing middleware.
 */
data class ExpressBodyOptions(
    val limitBytes: Long = 102_400L,
    val inflate: Boolean = true,
    val strict: Boolean = true,
    val contentType: String = "application/json",
)
