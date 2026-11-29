package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Configuration options for stream construction.
 */
data class KNodeStreamOptions(
    val highWaterMark: Int = 16384,
    val encoding: KNodeBufferEncoding? = null,
    val objectMode: Boolean = false,
    val autoDestroy: Boolean = true,
    val emitClose: Boolean = true
)
