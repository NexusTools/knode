package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions

internal object JvmChildStreamsMain {
    @JvmStatic
    fun main(args: Array<String>) {
        when (args.firstOrNull()) {
            "echo-stdin" -> {
                val input = System.`in`.readAllBytes().decodeToString()
                System.out.print("OUT:$input")
                System.out.flush()
                System.err.print("ERR:$input")
                System.err.flush()
            }
            "flood-stdout" -> {
                val block = ByteArray(8192) { 'Z'.code.toByte() }
                repeat(16) {
                    System.out.write(block)
                }
                System.out.flush()
            }
            "env-check" -> {
                System.out.print("ENV=${System.getenv("KNODE_TEST_ENV").orEmpty()}")
                System.out.flush()
            }
            "stderr-flood" -> {
                System.err.print("0123456789abcdef0123456789abcdef")
                System.err.flush()
            }
        }
    }
}

private fun sleepCommand(seconds: Int): Pair<String, List<String>> {
    val isWin = System.getProperty("os.name").lowercase().contains("win")
    return if (isWin) {
        "cmd.exe" to listOf("/d", "/s", "/c", "ping -n ${seconds + 1} 127.0.0.1 >nul")
    } else {
        "/bin/sh" to listOf("-c", "sleep $seconds")
    }
}

@JestSuite("JvmChildProcessExtended")
val jvmChildProcessExtendedSuite = jestSuite("JvmChildProcessExtended") {
    describe("JvmChildProcessExtended") {
        it("jvmBackendHandlesKillTimeoutAbortSignalAndShellBuilding") {
            val cp = KNodeChildProcessModuleImpl

            // Explicit shell building branches (cmd vs sh)
            val (cmdExe, cmdArgs) = PlatformChildProcess.buildExecShellCommand("echo hi", KNodeExecOptions(shell = "cmd.exe"))
            expect(cmdExe).toBe("cmd.exe")
            expect(cmdArgs).toEqual(listOf("/d", "/s", "/c", "echo hi"))

            val (shExe, shArgs) = PlatformChildProcess.buildExecShellCommand("echo hi", KNodeExecOptions(shell = "/bin/bash"))
            expect(shExe).toBe("/bin/bash")
            expect(shArgs).toEqual(listOf("-c", "echo hi"))

            // spawnSync timeout triggers kill & ETIMEDOUT
            val (sleepCmd, sleepArgs) = sleepCommand(5)
            val timedOutSync = cp.spawnSync(
                sleepCmd,
                sleepArgs,
                KNodeSpawnOptions(timeoutMs = 150L, killSignal = "SIGKILL", windowsHide = true)
            )
            expect((timedOutSync.error as? KNodeException)?.code).toBe("ETIMEDOUT")

            // Async spawn + explicit kill("SIGTERM") and AbortSignal cancellation
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var killedClose = false
            var abortedClose = false
            var timeoutClose = false
            val abortCtrl = KNodeAbortController()
            try {
                loop.withCurrent {
                    val child1 = cp.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(windowsHide = true))
                    child1.onClose { _, _ -> killedClose = true }
                    loop.setTimeout(80L) {
                        expect(child1.kill("SIGTERM")).toBe(true)
                        expect(child1.killed).toBe(true)
                    }

                    val child2 = cp.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(signal = abortCtrl.signal, windowsHide = true))
                    child2.onClose { _, _ -> abortedClose = true }
                    loop.setTimeout(100L) {
                        abortCtrl.abort()
                    }

                    val child3 = cp.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(timeoutMs = 120L, killSignal = "SIGKILL", windowsHide = true))
                    child3.onClose { _, _ -> timeoutClose = true }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            expect(killedClose).toBe(true)
            expect(abortedClose).toBe(true)
            expect(timeoutClose).toBe(true)
            expect(
                PlatformChildProcess.spawnProcess(
                    if (PlatformChildProcess.isWindows) "cmd.exe" else "/bin/sh",
                    if (PlatformChildProcess.isWindows) listOf("/c", "echo ok") else listOf("-c", "echo ok"),
                    KNodeSpawnOptions(windowsHide = true)
                ).apply {
                    waitForExit()
                    closeStdin()
                    closeStdin()
                    close()
                    close()
                }
            ).toBeNotNull()
        }

        it("jvmForkAndSpawnWithIpcCommunicateBidirectionallyOverSocketChannel") {
            val javaBin = java.io.File(System.getProperty("java.home"), "bin/java").absolutePath
            val cpPath = System.getProperty("java.class.path")
            val cp = KNodeChildProcessModuleImpl
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var reply: Any? = null
            var closedCode: Int? = -1
            var disconnected = false
            var ioErr: Throwable? = null
            try {
                loop.withCurrent {
                    val child = cp.spawnWithIpc(
                        javaBin,
                        listOf("-cp", cpPath, JvmIpcEchoChildMain::class.java.name, "argA"),
                        KNodeSpawnOptions(windowsHide = true)
                    )
                    expect(child.connected).toBe(true)
                    child.onError { ioErr = it }
                    child.onDisconnect { disconnected = true }
                    child.onMessage { msg ->
                        reply = msg
                        child.disconnect()
                    }
                    child.onClose { code, _ -> closedCode = code }
                    expect(child.send(mapOf("greeting" to "hello-jvm-ipc"))).toBe(true)
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            expect(ioErr).toBeNull()
            expect(disconnected).toBe(true)
            expect(closedCode).toBe(0)
            @Suppress("UNCHECKED_CAST")
            val replyMap = reply as? Map<String, Any?>
            expect(replyMap?.get("argCount")).toBe(1)
            @Suppress("UNCHECKED_CAST")
            val echoMap = replyMap?.get("echo") as? Map<String, Any?>
            expect(echoMap?.get("greeting")).toBe("hello-jvm-ipc")
        }

        it("execMaxBufferExecFileAsyncRefUnrefAndNonIpcSendErrorsWork") {
            val cp = KNodeChildProcessModuleImpl
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            val isWin = System.getProperty("os.name").lowercase().contains("win")
            var maxBufErr: KNodeException? = null
            var efOkOut = ""
            var efErr: KNodeException? = null
            var nonIpcSendCode: String? = null
            try {
                loop.withCurrent {
                    cp.exec(
                        if (isWin) "echo 0123456789abcdef" else "printf '0123456789abcdef'",
                        KNodeExecOptions(maxBuffer = 4, windowsHide = true)
                    ).catchError { err ->
                        maxBufErr = err as? KNodeException
                        com.nexustools.knode.model.KNodeExecResult(
                            com.nexustools.knode.buffer.KNodeBuffer.EMPTY,
                            com.nexustools.knode.buffer.KNodeBuffer.EMPTY
                        )
                    }

                    val (shBin, shArgs) = if (isWin) {
                        "cmd.exe" to listOf("/d", "/s", "/c", "echo jvm-execfile-ok")
                    } else {
                        "/bin/sh" to listOf("-c", "echo jvm-execfile-ok")
                    }
                    cp.execFile(shBin, shArgs, KNodeExecOptions(windowsHide = true)).then { res ->
                        efOkOut = res.stdout.toString()
                    }

                    val (failBin, failArgs) = if (isWin) {
                        "cmd.exe" to listOf("/d", "/s", "/c", "exit 9")
                    } else {
                        "/bin/sh" to listOf("-c", "exit 9")
                    }
                    cp.execFile(failBin, failArgs, KNodeExecOptions(windowsHide = true)).catchError { err ->
                        efErr = err as? KNodeException
                        com.nexustools.knode.model.KNodeExecResult(
                            com.nexustools.knode.buffer.KNodeBuffer.EMPTY,
                            com.nexustools.knode.buffer.KNodeBuffer.EMPTY
                        )
                    }

                    val plain = cp.spawn(shBin, shArgs, KNodeSpawnOptions(windowsHide = true))
                    plain.unref()
                    plain.ref()
                    try {
                        plain.send("no-ipc")
                    } catch (err: KNodeException) {
                        nonIpcSendCode = err.code
                    }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
            expect(maxBufErr?.code).toBe("ERR_CHILD_PROCESS_STDIO_MAXBUFFER")
            expect(efOkOut).toContain("jvm-execfile-ok")
            expect(efErr?.code).toBe("ERR_CHILD_PROCESS_EXIT")
            expect(nonIpcSendCode).toBe("ERR_IPC_CHANNEL_CLOSED")
        }

        it("coversStdinWriteEndStdoutBackpressureStderrShellArgsAndSyncErrorPaths") {
            val cp = KNodeChildProcessModuleImpl
            val javaBin = java.io.File(System.getProperty("java.home"), "bin/java").absolutePath
            val cpPath = System.getProperty("java.class.path")
            val mainName = JvmChildStreamsMain::class.java.name
            val isWin = PlatformChildProcess.isWindows

            // 1. spawnSync invalid cwd / missing binary / shell=true + args / execFile with shell / execFileSync / execSync error
            val badCwd = cp.spawnSync(javaBin, listOf("-version"), KNodeSpawnOptions(cwd = "/nonexistent_knode_cwd_xyz"))
            expect((badCwd.error as? KNodeException)?.code).toBe("ENOENT")

            val missingBin = cp.spawnSync("/nonexistent_knode_bin_xyz/app", emptyList(), KNodeSpawnOptions())
            expect((missingBin.error as? KNodeException)?.code).toBe("ENOENT")

            val shellSpawnSync = cp.spawnSync(
                "echo",
                listOf("shell-sync-arg"),
                KNodeSpawnOptions(shell = true, windowsHide = true)
            )
            expect(shellSpawnSync.status).toBe(0)
            expect(shellSpawnSync.stdout.toString()).toContain("shell-sync-arg")

            val efSyncPlain = cp.execFileSync(javaBin, listOf("-cp", cpPath, mainName, "env-check"), KNodeExecOptions(
                env = mapOf("KNODE_TEST_ENV" to "custom42"),
                windowsHide = true
            ))
            expect(efSyncPlain.toString()).toBe("ENV=custom42")

            val efSyncShell = cp.execFileSync(
                "echo",
                listOf("ef-shell-sync"),
                KNodeExecOptions(shell = if (isWin) "cmd.exe" else "/bin/sh", windowsHide = true)
            )
            expect(efSyncShell.toString()).toContain("ef-shell-sync")

            val efSyncFailCode = try {
                cp.execFileSync(
                    if (isWin) "cmd.exe" else "/bin/sh",
                    if (isWin) listOf("/d", "/s", "/c", "exit 7") else listOf("-c", "exit 7"),
                    KNodeExecOptions(windowsHide = true)
                )
                null
            } catch (err: KNodeException) {
                err.code
            }
            expect(efSyncFailCode).toBe("ERR_CHILD_PROCESS_EXIT")

            val execSyncFailCode = try {
                cp.execSync("exit 5", KNodeExecOptions(windowsHide = true))
                null
            } catch (err: KNodeException) {
                err.code
            }
            expect(execSyncFailCode).toBe("ERR_CHILD_PROCESS_EXIT")

            // 2. Async stdin write/end -> stdout & stderr echo, stdout backpressure pause/resume, execFile with shell, stderr maxBuffer
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            var outBuf = ""
            var errBuf = ""
            var spawnedCount = 0
            var exitedCode: Int? = -1
            var closedCode: Int? = -1
            var childPid: Int? = null
            var floodBytes = 0
            var efShellOut = ""
            var stderrMaxBufCode: String? = null
            var shellSpawnOut = ""
            try {
                loop.withCurrent {
                    val echoChild = cp.spawn(
                        javaBin,
                        listOf("-cp", cpPath, mainName, "echo-stdin"),
                        KNodeSpawnOptions(windowsHide = true)
                    )
                    childPid = echoChild.pid
                    echoChild.onSpawn { spawnedCount++ }
                    echoChild.stdout?.onData { outBuf += it.toString() }
                    echoChild.stderr?.onData { errBuf += it.toString() }
                    echoChild.onExit { code, _ -> exitedCode = code }
                    echoChild.onClose { code, _ ->
                        closedCode = code
                        echoChild.dispose()
                    }
                    echoChild.stdin?.write(KNodeBuffer.EMPTY)
                    echoChild.stdin?.write(KNodeBuffer.from("stdin-hello"))
                    echoChild.stdin?.end()

                    val floodChild = cp.spawn(
                        javaBin,
                        listOf("-cp", cpPath, mainName, "flood-stdout"),
                        KNodeSpawnOptions(windowsHide = true)
                    )
                    // Pause stdout initially to engage stdoutBackpressureGate, then attach onData on timer
                    floodChild.stdout?.pause()
                    loop.setTimeout(60L) {
                        floodChild.stdout?.onData { floodBytes += it.length }
                        floodChild.stdout?.resume()
                    }

                    cp.execFile(
                        "echo",
                        listOf("async-ef-shell"),
                        KNodeExecOptions(shell = if (isWin) "cmd.exe" else "/bin/sh", windowsHide = true)
                    ).then { res ->
                        efShellOut = res.stdout.toString()
                    }

                    val shSpawn = cp.spawn("echo", listOf("async-shell-arg"), KNodeSpawnOptions(shell = true, windowsHide = true))
                    shSpawn.stdout?.onData { shellSpawnOut += it.toString() }

                    cp.execFile(
                        javaBin,
                        listOf("-cp", cpPath, mainName, "stderr-flood"),
                        KNodeExecOptions(maxBuffer = 8, windowsHide = true)
                    ).catchError { err ->
                        stderrMaxBufCode = (err as? KNodeException)?.code
                        com.nexustools.knode.model.KNodeExecResult(KNodeBuffer.EMPTY, KNodeBuffer.EMPTY)
                    }
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
            expect((childPid ?: 0) > 0).toBe(true)
            expect(spawnedCount).toBe(1)
            expect(exitedCode).toBe(0)
            expect(closedCode).toBe(0)
            expect(outBuf).toBe("OUT:stdin-hello")
            expect(errBuf).toBe("ERR:stdin-hello")
            expect(floodBytes).toBe(16 * 8192)
            expect(efShellOut).toContain("async-ef-shell")
            expect(shellSpawnOut).toContain("async-shell-arg")
            expect(stderrMaxBufCode).toBe("ERR_CHILD_PROCESS_STDIO_MAXBUFFER")
        }
    }
}
