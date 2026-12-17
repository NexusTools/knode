package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:child_process` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeChildProcessModuleImpl : KNodeChildProcessModule {
    private inline fun target(): KNodeChildProcessModule {
        val resolved = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.CHILD_PROCESS)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.CHILD_PROCESS)
        if (resolved == null || resolved === this) throw KNodeUnsupportedCapabilityException("child_process")
        return resolved as KNodeChildProcessModule
    }

    actual fun spawnWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): KNodeChildProcess = target().spawn(command, args, options)

    actual fun openProcessIpcChannel(): KNodeIpcChannel? = null

    override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        target().spawn(command, args, options)

    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        target().exec(command, options)

    override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        target().execFile(file, args, options)

    override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult =
        target().spawnSync(command, args, options)

    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer =
        target().execSync(command, options)

    override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer =
        target().execFileSync(file, args, options)

    override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        target().fork(modulePath, args, options)
}
