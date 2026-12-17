package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.model.KNodeSpawnOptions

/**
 * Built-in `node:child_process` module implementation across JVM, Windows, Linux, macOS,
 * and JS/Wasm registry targets (with explicit capability rejection on iOS App Sandbox).
 */
expect object KNodeChildProcessModuleImpl : KNodeChildProcessModule {
    fun spawnWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions = KNodeSpawnOptions()
    ): KNodeChildProcess

    fun openProcessIpcChannel(): KNodeIpcChannel?
}
