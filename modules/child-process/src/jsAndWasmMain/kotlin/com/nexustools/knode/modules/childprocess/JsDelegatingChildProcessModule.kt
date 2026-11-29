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

internal object JsDelegatingChildProcessModule : KNodeChildProcessModule {
    private fun requireRegistered(): KNodeChildProcessModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.CHILD_PROCESS)
        if (loaded === this || loaded === KNodeChildProcessModuleImpl) {
            throw KNodeUnsupportedCapabilityException(
                capability = "child_process",
                message = "node:child_process is unavailable in Browser/unregistered JS runtimes"
            )
        }
        return loaded as KNodeChildProcessModule
    }

    override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        requireRegistered().spawn(command, args, options)

    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        requireRegistered().exec(command, options)

    override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        requireRegistered().execFile(file, args, options)

    override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult =
        requireRegistered().spawnSync(command, args, options)

    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer =
        requireRegistered().execSync(command, options)

    override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer =
        requireRegistered().execFileSync(file, args, options)

    override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        requireRegistered().fork(modulePath, args, options)
}
