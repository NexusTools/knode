package com.nexustools.knode.model

/**
 * Compilation and execution options for `vm` scripts.
 */
data class KNodeVmScriptOptions(
    val filename: String = "evalmachine.<anonymous>",
    val lineOffset: Int = 0,
    val columnOffset: Int = 0,
    val timeoutMs: Long? = null,
    val breakOnSigint: Boolean = false
)
