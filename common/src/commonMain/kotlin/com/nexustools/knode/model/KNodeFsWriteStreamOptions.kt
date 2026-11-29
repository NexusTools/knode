package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Options for `fs.createWriteStream`.
 */
data class KNodeFsWriteStreamOptions(
    val flags: String = "w",
    val encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8,
    val mode: Int = 0x1B6,
    val autoClose: Boolean = true,
    val start: Long? = null,
    val highWaterMark: Int = 16384
)
