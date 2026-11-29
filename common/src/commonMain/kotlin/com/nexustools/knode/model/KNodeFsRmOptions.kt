package com.nexustools.knode.model

/**
 * Options for `fs.rm` and `fs.rmSync`.
 */
data class KNodeFsRmOptions(
    val recursive: Boolean = false,
    val force: Boolean = false,
    val maxRetries: Int = 0,
    val retryDelayMs: Long = 100L
)
