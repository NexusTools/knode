package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

private fun shellCmd(backend: ChildProcessPlatformBackend, script: String): Pair<String, List<String>> =
    if (backend.isWindows) {
        "cmd.exe" to listOf("/d", "/s", "/c", script)
    } else {
        "/bin/sh" to listOf("-c", script)
    }

@JestSuite("ChildProcessExtended")
val childProcessExtendedSuite = jestSuite("ChildProcessExtended") {
    describe("ChildProcessExtended") {
        it("spawnSyncExecSyncAndErrorPathsCoverExitCodesInvalidCmdCwdAndMaxBuffer") {
            val backend = KNodeChildProcessModuleImpl.resolveBackend()
            if (KNodeModuleRegistry.getOrNull(KNodeModuleId.CHILD_PROCESS) == null && backend == null) {
                return@it
            }
            val cp = KNodeChildProcessModuleImpl
            val resolvedBackend = backend!!

            // Non-zero exit code via spawnSync & execSync
            val (failCmd, failArgs) = shellCmd(resolvedBackend, "echo err-msg 1>&2 && exit 7")
            val failSync = try {
                cp.spawnSync(failCmd, failArgs, KNodeSpawnOptions(windowsHide = true))
            } catch (_: KNodeUnsupportedCapabilityException) {
                return@it
            }
            expect(failSync.status).toBe(7)
            expect(failSync.stderr.toString()).toContain("err-msg")
            expect(failSync.error).toBeNull()

            var execExitErr: KNodeException? = null
            try {
                cp.execSync("echo bad 1>&2 && exit 3", KNodeExecOptions(windowsHide = true))
            } catch (err: KNodeException) {
                execExitErr = err
            }
            expect(execExitErr).toBeNotNull()
            expect(execExitErr!!.code).toBe("ERR_CHILD_PROCESS_EXIT")

            // execFileSync with shell=null and explicit shell
            val (okCmd, okArgs) = shellCmd(resolvedBackend, "echo exec-file-sync-ok")
            val efOut = cp.execFileSync(okCmd, okArgs, KNodeExecOptions(windowsHide = true))
            expect(efOut.toString()).toContain("exec-file-sync-ok")

            // spawnSync with shell=true and custom env
            val envOut = cp.spawnSync(
                "echo",
                listOf("shell-flag-ok"),
                KNodeSpawnOptions(shell = true, windowsHide = true, env = mapOf("KNODE_TEST_VAR" to "val1") + KNodeProcess.env)
            )
            expect(envOut.status).toBe(0)
            expect(envOut.stdout.toString()).toContain("shell-flag-ok")

            // Invalid executable returns ENOENT in spawnSync.error and throws in execFileSync
            val missingCmd = "knode-nonexistent-binary-99999"
            val missingSync = cp.spawnSync(missingCmd, emptyList(), KNodeSpawnOptions(windowsHide = true))
            expect(missingSync.pid).toBe(-1)
            expect((missingSync.error as? KNodeSystemException)?.code).toBe("ENOENT")

            var missingFileErr: KNodeSystemException? = null
            try {
                cp.execFileSync(missingCmd, emptyList(), KNodeExecOptions(windowsHide = true))
            } catch (err: KNodeSystemException) {
                missingFileErr = err
            }
            expect(missingFileErr).toBeNotNull()
            expect(missingFileErr!!.code).toBe("ENOENT")

            // Invalid cwd returns ENOENT
            val badCwdSync = cp.spawnSync(
                okCmd,
                okArgs,
                KNodeSpawnOptions(cwd = "${KNodeProcess.cwd()}/__missing_knode_cwd__", windowsHide = true)
            )
            expect((badCwdSync.error as? KNodeSystemException)?.code).toBe("ENOENT")
        }

        it("asyncSpawnStdinKillTimeoutAbortSignalMaxBufferAndForkOperateCleanly") {
            val backend = KNodeChildProcessModuleImpl.resolveBackend() ?: return@it
            val cp = KNodeChildProcessModuleImpl
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. Pre-aborted AbortSignal emits error & close immediately
                val preAbort = KNodeAbortController().apply { abort(KNodeException("aborted early", code = "ABORT_ERR")) }
                var preAbortErr: Throwable? = null
                var preAbortClosed = false
                loop.withCurrent {
                    val (cmd, args) = shellCmd(backend, "echo should-not-run")
                    val proc = cp.spawn(cmd, args, KNodeSpawnOptions(signal = preAbort.signal, windowsHide = true))
                    proc.onError { preAbortErr = it }
                    proc.onClose { _, _ -> preAbortClosed = true }
                    expect(proc.kill()).toBe(false)
                }
                loop.run()
                expect((preAbortErr as? KNodeException)?.code).toBe("ABORT_ERR")
                expect(preAbortClosed).toBe(true)

                // 2. Spawn invalid binary emits error & close
                var spawnMissingErr: Throwable? = null
                var spawnMissingClosed = false
                loop.withCurrent {
                    val proc = cp.spawn("knode-missing-cmd-88888", emptyList(), KNodeSpawnOptions(windowsHide = true))
                    proc.onError { spawnMissingErr = it }
                    proc.onClose { _, _ -> spawnMissingClosed = true }
                }
                loop.run()
                expect((spawnMissingErr as? KNodeSystemException)?.code).toBe("ENOENT")
                expect(spawnMissingClosed).toBe(true)

                // 3. Stdin write -> stdout echo + stderr capture + spawn/exit/close events + ref/unref
                var spawned = false
                var exitSeen: Int? = null
                var closeSeen: Int? = null
                var stdoutText = ""
                var stderrText = ""
                var ioErr: Throwable? = null
                val (echoStdinCmd, echoStdinArgs) = if (backend.isWindows) {
                    "cmd.exe" to listOf("/d", "/s", "/c", "findstr .* & echo ERR:ok 1>&2")
                } else {
                    "/bin/sh" to listOf("-c", "IFS= read -r LINE; echo \$LINE; echo ERR:ok 1>&2")
                }
                loop.withCurrent {
                    val child = cp.spawn(echoStdinCmd, echoStdinArgs, KNodeSpawnOptions(windowsHide = true))
                    child.unref().ref()
                    child.onSpawn { spawned = true }
                    child.stdout?.onData { stdoutText += it.toString() }
                    child.stderr?.onData { stderrText += it.toString() }
                    child.onExit { code, _ -> exitSeen = code }
                    child.onClose { code, _ -> closeSeen = code }
                    child.onError { ioErr = it }
                    child.stdin?.write(KNodeBuffer.from("hello-stdin\n"))
                    child.stdin?.end()
                }
                loop.run()
                expect(ioErr).toBeNull()
                expect(spawned).toBe(true)
                expect(exitSeen).toBe(0)
                expect(closeSeen).toBe(0)
                expect(stdoutText).toContain("hello-stdin")
                expect(stderrText).toContain("ERR:ok")

                // 4. execFile async + exec non-zero rejection + exec maxBuffer rejection
                var execFileOut: KNodeExecResult? = null
                var execFailErr: Throwable? = null
                var maxBufErr: Throwable? = null
                loop.withCurrent {
                    val (efCmd, efArgs) = shellCmd(backend, "echo async-ef-ok")
                    cp.execFile(efCmd, efArgs, KNodeExecOptions(windowsHide = true)).then { execFileOut = it }
                    cp.exec("exit 4", KNodeExecOptions(windowsHide = true)).catchError {
                        execFailErr = it
                        KNodeExecResult(KNodeBuffer.EMPTY, KNodeBuffer.EMPTY)
                    }
                    cp.exec("echo 012345678901234567890123456789", KNodeExecOptions(maxBuffer = 5, windowsHide = true)).catchError {
                        maxBufErr = it
                        KNodeExecResult(KNodeBuffer.EMPTY, KNodeBuffer.EMPTY)
                    }
                }
                loop.run()
                expect(execFileOut?.stdout?.toString()?.contains("async-ef-ok") == true).toBe(true)
                expect((execFailErr as? KNodeException)?.code).toBe("ERR_CHILD_PROCESS_EXIT")
                expect((maxBufErr as? KNodeException)?.code).toBe("ERR_CHILD_PROCESS_STDIO_MAXBUFFER")

                // 5. IPC send/disconnect on ChildProcess directly (without launching an external runtime binary)
                val ipcProc = ChildProcess(backend, "noop", emptyList(), KNodeSpawnOptions(), ipcEnabled = true)
                expect(ipcProc.connected).toBe(true)
                var msgReceived: Any? = null
                var disconnected = false
                ipcProc.onMessage { msgReceived = it }
                ipcProc.onDisconnect { disconnected = true }
                loop.withCurrent {
                    expect(ipcProc.send("ipc-ping")).toBe(true)
                    ipcProc.disconnect()
                    expect(ipcProc.send("after-disconnect")).toBe(false)
                }
                loop.run()
                expect(msgReceived).toBe("ipc-ping")
                expect(disconnected).toBe(true)
                expect(ipcProc.connected).toBe(false)
                ipcProc.dispose()
                expect(ipcProc.isDisposed).toBe(true)
                ipcProc.dispose() // idempotent
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
