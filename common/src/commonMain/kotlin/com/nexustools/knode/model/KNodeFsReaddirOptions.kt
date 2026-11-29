package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Options for `fs.readdir` and `fs.readdirSync`.
 */
data class KNodeFsReaddirOptions(
    val recursive: Boolean = false,
    val encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
)
