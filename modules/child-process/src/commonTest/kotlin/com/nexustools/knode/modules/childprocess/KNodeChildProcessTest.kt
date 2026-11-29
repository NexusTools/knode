package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeChildProcessTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun spawnExecAndExecSyncOperateWithExitCodeAndStdout() {
        val backend = KNodeChildProcessModuleImpl.resolveBackend()
        if (KNodeModuleRegistry.getOrNull(KNodeModuleId.CHILD_PROCESS) == null && backend == null) {
            return
        }
        val cmdLine = "echo knode-cp-ok"
        val outSync = try {
            KNodeChildProcessModuleImpl.execSync(cmdLine, KNodeExecOptions(windowsHide = true))
        } catch (_: KNodeUnsupportedCapabilityException) {
            return
        }
        assertTrue(outSync.toString().contains("knode-cp-ok"))

        val syncRes = if (backend!!.isWindows) {
            KNodeChildProcessModuleImpl.spawnSync(
                "cmd.exe",
                listOf("/d", "/s", "/c", "echo spawn-sync-123"),
                KNodeSpawnOptions(windowsHide = true)
            )
        } else {
            KNodeChildProcessModuleImpl.spawnSync(
                "/bin/sh",
                listOf("-c", "echo spawn-sync-123"),
                KNodeSpawnOptions()
            )
        }
        assertTrue(syncRes.pid > 0 || KNodeProcess.platform == "android")
        assertEquals(0, syncRes.status)
        assertTrue(syncRes.stdout.toString().contains("spawn-sync-123"))

        val loop = KNodeEventLoop.current()
        var asyncStdout = ""
        var spawnOut = ""
        var exitCode: Int? = null
        var failure: Throwable? = null
        loop.withCurrent {
            KNodeChildProcessModuleImpl.exec("echo exec-async-456", KNodeExecOptions(windowsHide = true))
                .then { res -> asyncStdout = res.stdout.toString() }
                .catchError { failure = it }

            val child = if (backend.isWindows) {
                KNodeChildProcessModuleImpl.spawn(
                    "cmd.exe",
                    listOf("/d", "/s", "/c", "echo stream-out-789"),
                    KNodeSpawnOptions(windowsHide = true)
                )
            } else {
                KNodeChildProcessModuleImpl.spawn(
                    "/bin/sh",
                    listOf("-c", "echo stream-out-789"),
                    KNodeSpawnOptions()
                )
            }
            assertNotNull(child.stdout)
            child.stdout?.onData { chunk -> spawnOut += chunk.toString() }
            child.onClose { code, _ -> exitCode = code }
            child.onError { failure = it }
        }
        loop.run()
        failure?.let { throw it }
        assertTrue(asyncStdout.contains("exec-async-456"))
        assertEquals(0, exitCode)
        assertTrue(spawnOut.contains("stream-out-789"))

        KNodeModuleRegistry.registerProvider(KNodeChildProcessModuleProvider)
        assertSame(KNodeChildProcessModuleImpl, KNode.childProcess)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.CHILD_PROCESS))
    }
}
