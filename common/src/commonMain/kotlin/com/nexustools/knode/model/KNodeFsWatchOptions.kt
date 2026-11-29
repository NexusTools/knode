package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Options for `fs.watch`.
 */
data class KNodeFsWatchOptions(
    val persistent: Boolean = true,
    val recursive: Boolean = false,
    val encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8,
    val signal: KNodeAbortSignal? = null
)
