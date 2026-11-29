package com.nexustools.knode.model

/**
 * Options for `fs.mkdir` and `fs.mkdirSync`.
 */
data class KNodeFsMkdirOptions(
    val recursive: Boolean = false,
    val mode: Int = 0x1FF
)
