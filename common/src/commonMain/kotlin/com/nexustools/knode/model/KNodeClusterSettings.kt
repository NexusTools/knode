package com.nexustools.knode.model

/**
 * Configuration settings for `cluster.setupPrimary`.
 */
data class KNodeClusterSettings(
    val exec: String? = null,
    val args: List<String> = emptyList(),
    val silent: Boolean = false,
    val execArgv: List<String> = emptyList(),
    val cwd: String? = null
)
