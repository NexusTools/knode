package com.nexustools.knode.model

import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Options for `child_process.spawn`, `spawnSync`, and `fork`.
 */
data class KNodeSpawnOptions(
    val cwd: String? = null,
    val env: Map<String, String>? = null,
    val argv0: String? = null,
    val shell: Boolean = false,
    val shellPath: String? = null,
    val detached: Boolean = false,
    val windowsHide: Boolean = false,
    val timeoutMs: Long? = null,
    val killSignal: String = "SIGTERM",
    val signal: KNodeAbortSignal? = null
)
