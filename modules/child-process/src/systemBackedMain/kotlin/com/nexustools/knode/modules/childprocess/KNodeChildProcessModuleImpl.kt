package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Built-in `node:child_process` module implementation across JVM, Windows, Linux, macOS,
 * and iOS (with explicit capability rejection on iOS App Sandbox).
 */
actual object KNodeChildProcessModuleImpl : KNodeChildProcessModule {
    override fun spawn(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): KNodeChildProcess {
        val (resolvedCmd, resolvedArgs) = if (options.shell || options.shellPath != null) {
            val joined = if (args.isEmpty()) command else "$command ${args.joinToString(" ")}"
            buildShellCommand(joined, options.shellPath)
        } else {
            command to args
        }
        return ChildProcess(resolvedCmd, resolvedArgs, options).start()
    }

    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> {
        val (shellCmd, shellArgs) = PlatformChildProcess.buildExecShellCommand(command, options)
        return runExec(shellCmd, shellArgs, options)
    }

    override fun execFile(
        file: String,
        args: List<String>,
        options: KNodeExecOptions
    ): KNodePromise<KNodeExecResult> {
        val shell = options.shell
        return if (shell != null) {
            val joined = if (args.isEmpty()) file else "$file ${args.joinToString(" ")}"
            val (cmd, shArgs) = PlatformChildProcess.buildExecShellCommand(joined, options)
            runExec(cmd, shArgs, options)
        } else {
            runExec(file, args, options)
        }
    }

    override fun spawnSync(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): KNodeSpawnSyncResult {
        val (resolvedCmd, resolvedArgs) = if (options.shell || options.shellPath != null) {
            val joined = if (args.isEmpty()) command else "$command ${args.joinToString(" ")}"
            buildShellCommand(joined, options.shellPath)
        } else {
            command to args
        }
        val handle = try {
            PlatformChildProcess.spawnProcess(resolvedCmd, resolvedArgs, options)
        } catch (err: Exception) {
            return KNodeSpawnSyncResult(
                pid = -1,
                stdout = KNodeBuffer.EMPTY,
                stderr = KNodeBuffer.EMPTY,
                status = null,
                error = err
            )
        }
        val pidVal = handle.pid ?: -1
        return runChildSyncBlocking {
            val outDeferred = async { drainHandleStream { handle.readStdoutChunk(65536) } }
            val errDeferred = async { drainHandleStream { handle.readStderrChunk(65536) } }
            val exitDeferred = async { handle.waitForExit() }
            val timeoutMs = options.timeoutMs ?: 0L
            val timedOut: Boolean
            val exitPair: Pair<Int?, String?> = if (timeoutMs > 0L) {
                val res = withTimeoutOrNull(timeoutMs) { exitDeferred.await() }
                if (res == null) {
                    timedOut = true
                    handle.kill(options.killSignal)
                    exitDeferred.await()
                } else {
                    timedOut = false
                    res
                }
            } else {
                timedOut = false
                exitDeferred.await()
            }
            val outBytes = outDeferred.await()
            val errBytes = errDeferred.await()
            handle.close()
            KNodeSpawnSyncResult(
                pid = pidVal,
                stdout = KNodeBuffer.wrap(outBytes),
                stderr = KNodeBuffer.wrap(errBytes),
                status = exitPair.first,
                signal = exitPair.second,
                error = if (timedOut) KNodeException("Process timed out", code = "ETIMEDOUT") else null
            )
        }
    }

    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer {
        val (cmd, args) = PlatformChildProcess.buildExecShellCommand(command, options)
        return runExecSync(cmd, args, options)
    }

    override fun execFileSync(
        file: String,
        args: List<String>,
        options: KNodeExecOptions
    ): KNodeBuffer {
        return if (options.shell != null) {
            val joined = if (args.isEmpty()) file else "$file ${args.joinToString(" ")}"
            val (cmd, shArgs) = PlatformChildProcess.buildExecShellCommand(joined, options)
            runExecSync(cmd, shArgs, options)
        } else {
            runExecSync(file, args, options)
        }
    }

    actual fun spawnWithIpc(
        command: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): KNodeChildProcess = ChildProcess(command, args, options, ipcEnabled = true).start()

    actual fun openProcessIpcChannel(): KNodeIpcChannel? =
        PlatformChildProcess.openInheritedIpcChannel()?.let { ChildProcessIpcEndpoint(it, manageLoopRef = true).start() }

    override fun fork(
        modulePath: String,
        args: List<String>,
        options: KNodeSpawnOptions
    ): KNodeChildProcess {
        val execBinary = KNodeProcess.execPath.ifEmpty {
            throw KNodeException("Unable to determine runtime executable for child_process.fork", code = "ERR_INVALID_STATE")
        }
        val mergedEnv = (options.env ?: KNodeProcess.env).toMutableMap()
        mergedEnv["KNODE_FORK_MODULE"] = modulePath
        val forkOpts = options.copy(env = mergedEnv)
        return ChildProcess(execBinary, listOf(modulePath) + args, forkOpts, ipcEnabled = true).start()
    }

    private fun runExec(
        file: String,
        args: List<String>,
        options: KNodeExecOptions
    ): KNodePromise<KNodeExecResult> {
        val loop = KNodeEventLoop.current()
        val resolvers = KNodePromise.withResolvers<KNodeExecResult>(loop)
        val spawnOpts = KNodeSpawnOptions(
            cwd = options.cwd,
            env = options.env,
            windowsHide = options.windowsHide,
            timeoutMs = if (options.timeoutMs > 0L) options.timeoutMs else null,
            killSignal = options.killSignal,
            signal = options.signal
        )
        val proc = spawn(file, args, spawnOpts)
        val outChunks = mutableListOf<KNodeBuffer>()
        val errChunks = mutableListOf<KNodeBuffer>()
        var totalOut = 0
        var totalErr = 0
        var settled = false

        fun rejectOnce(err: Throwable) {
            if (!settled) {
                settled = true
                resolvers.reject(err)
            }
        }

        proc.stdout?.onData { buf ->
            totalOut += buf.length
            if (options.maxBuffer > 0 && totalOut > options.maxBuffer) {
                proc.kill(options.killSignal)
                rejectOnce(KNodeException("stdout maxBuffer length exceeded", code = "ERR_CHILD_PROCESS_STDIO_MAXBUFFER"))
            } else {
                outChunks.add(buf)
            }
        }
        proc.stderr?.onData { buf ->
            totalErr += buf.length
            if (options.maxBuffer > 0 && totalErr > options.maxBuffer) {
                proc.kill(options.killSignal)
                rejectOnce(KNodeException("stderr maxBuffer length exceeded", code = "ERR_CHILD_PROCESS_STDIO_MAXBUFFER"))
            } else {
                errChunks.add(buf)
            }
        }
        proc.onError { rejectOnce(it) }
        proc.onClose { code, sig ->
            if (settled) return@onClose
            val outBuf = if (outChunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(outChunks)
            val errBuf = if (errChunks.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(errChunks)
            if (code == 0 && sig == null) {
                settled = true
                resolvers.resolve(KNodeExecResult(stdout = outBuf, stderr = errBuf))
            } else {
                settled = true
                val err = KNodeException(
                    message = "Command failed: $file ${args.joinToString(" ")} (exit=$code, signal=$sig)\n${errBuf.toString()}",
                    code = if (sig != null) "ERR_CHILD_PROCESS_SIGNAL" else "ERR_CHILD_PROCESS_EXIT"
                )
                resolvers.reject(err)
            }
        }
        return resolvers.promise
    }

    private fun runExecSync(
        file: String,
        args: List<String>,
        options: KNodeExecOptions
    ): KNodeBuffer {
        val result = spawnSync(
            command = file,
            args = args,
            options = KNodeSpawnOptions(
                cwd = options.cwd,
                env = options.env,
                windowsHide = options.windowsHide,
                timeoutMs = if (options.timeoutMs > 0L) options.timeoutMs else null,
                killSignal = options.killSignal,
                signal = options.signal
            )
        )
        val syncErr = result.error
        if (syncErr != null) throw syncErr
        if (result.status != 0 || result.signal != null) {
            throw KNodeException(
                message = "Command failed synchronously: $file (status=${result.status}, signal=${result.signal}): ${result.stderr.toString()}",
                code = "ERR_CHILD_PROCESS_EXIT"
            )
        }
        return result.stdout
    }

    private fun buildShellCommand(joined: String, shellPath: String?): Pair<String, List<String>> {
        return PlatformChildProcess.buildExecShellCommand(joined, KNodeExecOptions(shell = shellPath))
    }

    private fun drainHandleStream(reader: () -> ByteArray?): ByteArray {
        val parts = mutableListOf<ByteArray>()
        while (true) {
            val chunk = reader() ?: break
            if (chunk.isNotEmpty()) parts.add(chunk)
        }
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var off = 0
        for (p in parts) {
            p.copyInto(out, off)
            off += p.size
        }
        return out
    }
}
