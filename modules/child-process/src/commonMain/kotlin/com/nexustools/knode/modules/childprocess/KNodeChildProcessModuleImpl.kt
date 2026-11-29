package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.promise.KNodePromise

/**
 * Built-in `node:child_process` module implementation across JVM, Windows, Linux, macOS,
 * and JS/Wasm registry targets (with explicit capability rejection on iOS App Sandbox).
 */
object KNodeChildProcessModuleImpl : KNodeChildProcessModule {
    private val delegate: KNodeChildProcessModule by lazy { createPlatformChildProcessModule() }

    internal fun resolveBackend(): ChildProcessPlatformBackend? =
        (delegate as? BasePlatformChildProcessModule)?.backend

    override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        delegate.spawn(command, args, options)

    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        delegate.exec(command, options)

    override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        delegate.execFile(file, args, options)

    override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult =
        delegate.spawnSync(command, args, options)

    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer =
        delegate.execSync(command, options)

    override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer =
        delegate.execFileSync(file, args, options)

    override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        delegate.fork(modulePath, args, options)
}
