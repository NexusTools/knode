package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class JvmChildProcessExtendedTest {
    private fun sleepCommand(seconds: Int): Pair<String, List<String>> {
        val isWin = System.getProperty("os.name").lowercase().contains("win")
        return if (isWin) {
            "cmd.exe" to listOf("/d", "/s", "/c", "ping -n ${seconds + 1} 127.0.0.1 >nul")
        } else {
            "/bin/sh" to listOf("-c", "sleep $seconds")
        }
    }

    @Test
    fun jvmBackendHandlesKillTimeoutAbortSignalAndShellBuilding() {
        val backend = JvmChildProcessBackend()
        val mod = BasePlatformChildProcessModule(backend)

        // Explicit shell building branches (cmd vs sh)
        val (cmdExe, cmdArgs) = backend.buildExecShellCommand("echo hi", KNodeExecOptions(shell = "cmd.exe"))
        assertEquals("cmd.exe", cmdExe)
        assertEquals(listOf("/d", "/s", "/c", "echo hi"), cmdArgs)

        val (shExe, shArgs) = backend.buildExecShellCommand("echo hi", KNodeExecOptions(shell = "/bin/bash"))
        assertEquals("/bin/bash", shExe)
        assertEquals(listOf("-c", "echo hi"), shArgs)

        // spawnSync timeout triggers kill & ETIMEDOUT
        val (sleepCmd, sleepArgs) = sleepCommand(5)
        val timedOutSync = mod.spawnSync(
            sleepCmd,
            sleepArgs,
            KNodeSpawnOptions(timeoutMs = 150L, killSignal = "SIGKILL", windowsHide = true)
        )
        assertEquals("ETIMEDOUT", (timedOutSync.error as? KNodeException)?.code)

        // Async spawn + explicit kill("SIGTERM") and AbortSignal cancellation
        val loop = KNodeEventLoop.current()
        var killedClose = false
        var abortedClose = false
        var timeoutClose = false
        val abortCtrl = KNodeAbortController()
        loop.withCurrent {
            val child1 = mod.spawn(sleepCmd, sleepArgs, KNodeSpawnOptions(windowsHide = true))
            child1.onClose { _, _ -> killedClose = true }
            loop.setTimeout(80L) {
                assertTrue(child1.kill("SIGTERM"))
                assertTrue(child1.killed)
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
        assertTrue(killedClose)
        assertTrue(abortedClose)
        assertTrue(timeoutClose)
        assertNotNull(backend.spawnProcess(if (backend.isWindows) "cmd.exe" else "/bin/sh", if (backend.isWindows) listOf("/c", "echo ok") else listOf("-c", "echo ok"), KNodeSpawnOptions(windowsHide = true)).apply {
            waitForExit()
            close()
        })
    }
}
