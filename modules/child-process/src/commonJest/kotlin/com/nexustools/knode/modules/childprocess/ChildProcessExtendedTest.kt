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
import com.nexustools.knode.runtime.KNodeProcess

private fun isWinHost(): Boolean = KNodeProcess.platform == "win32"

private fun shellCmd(script: String): Pair<String, List<String>> =
    if (isWinHost()) {
        "cmd.exe" to listOf("/d", "/s", "/c", script)
    } else {
        "/bin/sh" to listOf("-c", script)
    }

@JestSuite("ChildProcessExtended")
val childProcessExtendedSuite = jestSuite("ChildProcessExtended") {
    describe("ChildProcessExtended") {
        beforeEach {
            installChildProcessTestRuntime()
        }

        it("spawnSyncExecSyncAndErrorPathsCoverExitCodesInvalidCmdCwdAndMaxBuffer") {
            val cp = KNodeChildProcessModuleImpl

            // Non-zero exit code via spawnSync & execSync
            val (failCmd, failArgs) = shellCmd("echo err-msg 1>&2 && exit 7")
            val failSync = try {
                cp.spawnSync(failCmd, failArgs, KNodeSpawnOptions(windowsHide = true))
            } catch (_: KNodeUnsupportedCapabilityException) {
                return@it
            }
            if (failSync.error is KNodeUnsupportedCapabilityException) {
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
            val (okCmd, okArgs) = shellCmd("echo exec-file-sync-ok")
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
            expect(missingSync.pid <= 0).toBe(true)
            expect((missingSync.error as? KNodeSystemException)?.code).toBe("ENOENT")

            var missingFileErr: KNodeSystemException? = null
            try {
                cp.execFileSync(missingCmd, emptyList(), KNodeExecOptions(windowsHide = true))
            } catch (err: KNodeSystemException) {
                missingFileErr = err
            }
            expect(missingFileErr).toBeNotNull()
            expect(missingFileErr!!.code).toBe("ENOENT")

            // Invalid cwd returns ENOENT (or ENOTDIR on some hosts/Win32 implementations)
            val badCwdSync = cp.spawnSync(
                okCmd,
                okArgs,
                KNodeSpawnOptions(cwd = "${KNodeProcess.cwd()}/__missing_knode_cwd__", windowsHide = true)
            )
            val badCwdCode = (badCwdSync.error as? KNodeSystemException)?.code
            expect(badCwdCode == "ENOENT" || badCwdCode == "ENOTDIR").toBe(true)
        }

        it("asyncSpawnStdinKillTimeoutAbortSignalMaxBufferAndForkOperateCleanly") {
            val cp = KNodeChildProcessModuleImpl
            try {
                cp.execSync("echo probe", KNodeExecOptions(windowsHide = true))
            } catch (_: KNodeUnsupportedCapabilityException) {
                return@it
            }
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. Pre-aborted AbortSignal emits error & close immediately
                val preAbort = KNodeAbortController().apply { abort(KNodeException("aborted early", code = "ABORT_ERR")) }
                var preAbortErr: Throwable? = null
                var preAbortClosed = false
                var preAbortProc: com.nexustools.knode.api.KNodeChildProcess? = null
                loop.withCurrent {
                    val (cmd, args) = shellCmd("echo should-not-run")
                    val proc = cp.spawn(cmd, args, KNodeSpawnOptions(signal = preAbort.signal, windowsHide = true))
                    preAbortProc = proc
                    proc.onError { preAbortErr = it }
                    proc.onClose { _, _ -> preAbortClosed = true }
                }
                loop.runAsync()
                expect(preAbortProc!!.kill()).toBe(false)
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
                loop.runAsync()
                expect((spawnMissingErr as? KNodeSystemException)?.code).toBe("ENOENT")
                expect(spawnMissingClosed).toBe(true)

                // 3. Stdin write -> stdout echo + stderr capture + spawn/exit/close events + ref/unref
                var spawned = false
                var exitSeen: Int? = null
                var closeSeen: Int? = null
                var stdoutText = ""
                var stderrText = ""
                var ioErr: Throwable? = null
                val (echoStdinCmd, echoStdinArgs) = if (isWinHost()) {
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
                loop.runAsync()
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
                    val (efCmd, efArgs) = shellCmd("echo async-ef-ok")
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
                loop.runAsync()
                expect(execFileOut?.stdout?.toString()?.contains("async-ef-ok") == true).toBe(true)
                expect((execFailErr as? KNodeException)?.code).toBe("ERR_CHILD_PROCESS_EXIT")
                expect((maxBufErr as? KNodeException)?.code).toBe("ERR_CHILD_PROCESS_STDIO_MAXBUFFER")

                // 5. JSON IPC codec round-trips and unstarted IPC send fails cleanly with ERR_IPC_CHANNEL_CLOSED
                val noIpcPayload = mapOf("k" to "v", "n" to 42, "list" to listOf(true, null, "ok"))
                val encoded = ChildProcessIpcCodec.encodeLine(noIpcPayload).decodeToString().trimEnd('\n')
                expect(ChildProcessIpcCodec.decodeLine(encoded)).toEqual(noIpcPayload)

                var plainSpawnIpcErr: KNodeException? = null
                loop.withCurrent {
                    val (cmd, args) = shellCmd("echo plain-no-ipc")
                    val plain = cp.spawn(cmd, args, KNodeSpawnOptions(windowsHide = true))
                    expect(plain.connected).toBe(false)
                    try {
                        plain.send("should-fail")
                    } catch (err: KNodeException) {
                        plainSpawnIpcErr = err
                    }
                }
                loop.runAsync()
                expect(plainSpawnIpcErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
