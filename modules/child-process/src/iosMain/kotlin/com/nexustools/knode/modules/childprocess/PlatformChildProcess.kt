@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions

internal actual object PlatformChildProcess {
    actual val isWindows: Boolean = false

    actual fun buildExecShellCommand(command: String, options: KNodeExecOptions): Pair<String, List<String>> =
        throw KNodeUnsupportedCapabilityException(
            capability = "child_process",
            message = "iOS App Sandbox prohibits spawning or executing child processes"
        )

    actual fun spawnProcess(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle =
        throw KNodeUnsupportedCapabilityException(
            capability = "child_process",
            message = "iOS App Sandbox prohibits spawning child processes"
        )

    actual fun spawnProcessWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): ChildProcessBackendHandle =
        throw KNodeUnsupportedCapabilityException(
            capability = "child_process",
            message = "iOS App Sandbox prohibits spawning child processes"
        )

    actual fun openInheritedIpcChannel(): ChildProcessIpcTransport? = null
}
