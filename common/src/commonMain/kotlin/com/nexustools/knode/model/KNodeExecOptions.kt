package com.nexustools.knode.model

import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Options for `child_process.exec` and `execFile`.
 */
data class KNodeExecOptions(
    val cwd: String? = null,
    val env: Map<String, String>? = null,
    val encoding: KNodeBufferEncoding? = KNodeBufferEncoding.UTF8,
    val shell: String? = null,
    val timeoutMs: Long = 0L,
    val maxBuffer: Int = 1024 * 1024,
    val killSignal: String = "SIGTERM",
    val windowsHide: Boolean = false,
    val signal: KNodeAbortSignal? = null
)
