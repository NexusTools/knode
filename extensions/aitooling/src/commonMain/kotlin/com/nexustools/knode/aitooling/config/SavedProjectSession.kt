package com.nexustools.knode.aitooling.config

/**
 * Persisted workspace/project session entry in [AppConfig].
 */
data class SavedProjectSession(
    val id: String = "",
    val title: String = "",
    val folderPath: String = "",
    val isSSH: Boolean = false,
    val sshConfig: SshSessionConfig? = null
)
