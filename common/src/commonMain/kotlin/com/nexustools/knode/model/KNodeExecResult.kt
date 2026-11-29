package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Captured stdout and stderr output returned by `child_process.exec` / `execFile`.
 */
data class KNodeExecResult(
    val stdout: KNodeBuffer,
    val stderr: KNodeBuffer
)
