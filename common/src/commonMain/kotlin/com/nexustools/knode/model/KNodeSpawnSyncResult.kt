package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Synchronous process completion result returned by `child_process.spawnSync`.
 */
data class KNodeSpawnSyncResult(
    val pid: Int,
    val stdout: KNodeBuffer,
    val stderr: KNodeBuffer,
    val status: Int?,
    val signal: String? = null,
    val error: Throwable? = null
)
