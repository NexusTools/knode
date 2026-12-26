package com.nexustools.knode.express.middleware

/**
 * Configuration options for [ExpressCompressionMiddleware].
 */
data class ExpressCompressionOptions(
    val thresholdBytes: Int = 1024,
    val level: Int = 6,
)
