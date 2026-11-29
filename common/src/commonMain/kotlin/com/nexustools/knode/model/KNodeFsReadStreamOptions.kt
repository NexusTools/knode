package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Options for `fs.createReadStream`.
 */
data class KNodeFsReadStreamOptions(
    val flags: String = "r",
    val encoding: KNodeBufferEncoding? = null,
    val mode: Int = 0x1B6,
    val autoClose: Boolean = true,
    val start: Long = 0L,
    val end: Long? = null,
    val highWaterMark: Int = 65536
)
