package com.nexustools.knode.aitooling.config

/**
 * SSH connection metadata for a [SavedProjectSession].
 */
data class SshSessionConfig(
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val auth: String = "",
    val remotePath: String = ""
)
