package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:child_process` module contract for spawning and communicating with subprocesses.
 */
interface KNodeChildProcessModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.CHILD_PROCESS

    fun spawn(
        command: String,
        args: List<String> = emptyList(),
        options: KNodeSpawnOptions = KNodeSpawnOptions()
    ): KNodeChildProcess

    fun exec(
        command: String,
        options: KNodeExecOptions = KNodeExecOptions()
    ): KNodePromise<KNodeExecResult>

    fun execFile(
        file: String,
        args: List<String> = emptyList(),
        options: KNodeExecOptions = KNodeExecOptions()
    ): KNodePromise<KNodeExecResult>

    fun spawnSync(
        command: String,
        args: List<String> = emptyList(),
        options: KNodeSpawnOptions = KNodeSpawnOptions()
    ): KNodeSpawnSyncResult

    fun execSync(
        command: String,
        options: KNodeExecOptions = KNodeExecOptions()
    ): KNodeBuffer

    fun execFileSync(
        file: String,
        args: List<String> = emptyList(),
        options: KNodeExecOptions = KNodeExecOptions()
    ): KNodeBuffer

    fun fork(
        modulePath: String,
        args: List<String> = emptyList(),
        options: KNodeSpawnOptions = KNodeSpawnOptions()
    ): KNodeChildProcess
}
