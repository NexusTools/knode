package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions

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
            val backend = JvmChildProcessBackend()
            val mod = BasePlatformChildProcessModule(backend)

            // Explicit shell building branches (cmd vs sh)
            val (cmdExe, cmdArgs) = backend.buildExecShellCommand("echo hi", KNodeExecOptions(shell = "cmd.exe"))
            expect(cmdExe).toBe("cmd.exe")
            expect(cmdArgs).toEqual(listOf("/d", "/s", "/c", "echo hi"))

            val (shExe, shArgs) = backend.buildExecShellCommand("echo hi", KNodeExecOptions(shell = "/bin/bash"))
            expect(shExe).toBe("/bin/bash")
            expect(shArgs).toEqual(listOf("-c", "echo hi"))

            // spawnSync timeout triggers kill & ETIMEDOUT
            val (sleepCmd, sleepArgs) = sleepCommand(5)
            val timedOutSync = mod.spawnSync(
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
                    val child1 = mod.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(windowsHide = true))
                    child1.onClose { _, _ -> killedClose = true }
                    loop.setTimeout(80L) {
                        expect(child1.kill("SIGTERM")).toBe(true)
                        expect(child1.killed).toBe(true)
                    }

                    val child2 = mod.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(signal = abortCtrl.signal, windowsHide = true))
                    child2.onClose { _, _ -> abortedClose = true }
                    loop.setTimeout(100L) {
                        abortCtrl.abort()
                    }

                    val child3 = mod.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(timeoutMs = 120L, killSignal = "SIGKILL", windowsHide = true))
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
                backend.spawnProcess(
                    if (backend.isWindows) "cmd.exe" else "/bin/sh",
                    if (backend.isWindows) listOf("/c", "echo ok") else listOf("-c", "echo ok"),
                    KNodeSpawnOptions(windowsHide = true)
                ).apply {
                    waitForExit()
                    close()
                }
            ).toBeNotNull()
        }
    }
}
