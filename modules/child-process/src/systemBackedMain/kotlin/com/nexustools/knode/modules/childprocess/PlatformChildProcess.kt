package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions

internal expect object PlatformChildProcess {
    val isWindows: Boolean

    fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle

    fun spawnProcessWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle

    fun openInheritedIpcChannel(): ChildProcessIpcTransport?

    fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>>
}
