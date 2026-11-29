package com.nexustools.knode.modules.cluster

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeClusterTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun primaryForksWorkerTracksLifecycleAndEmitsExit() {
        KNodeModuleRegistry.registerProvider(KNodeClusterModuleProvider)
        assertSame(KNodeCluster, KNode.cluster)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.CLUSTER))

        if (!KNodeCluster.isNativeBackend()) {
            return
        }

        assertTrue(KNodeCluster.isPrimary)
        assertFalse(KNodeCluster.isWorker)

        val isWin = KNodeOs.platform() == "win32" || KNodeOs.tmpdir().contains('\\') || KNodeOs.homedir().contains('\\')
        if (isWin) {
            KNodeCluster.setupPrimary(
                KNodeClusterSettings(
                    exec = "cmd.exe",
                    args = listOf("/d", "/s", "/c", "echo cluster-worker-%KNODE_CLUSTER_WORKER_ID%")
                )
            )
        } else {
            KNodeCluster.setupPrimary(
                KNodeClusterSettings(
                    exec = "/bin/sh",
                    args = listOf("-c", "echo cluster-worker-\$KNODE_CLUSTER_WORKER_ID")
                )
            )
        }

        var forkedId = -1
        var exitedCode: Int? = null
        var stdoutText = ""
        var ipcEcho: Any? = null

        val forkDisp = KNodeCluster.onFork { w -> forkedId = w.id }
        val exitDisp = KNodeCluster.onExit { w, code, _ ->
            if (w.id == forkedId) exitedCode = code
        }

        val loop = KNodeEventLoop.current()
        try {
            loop.withCurrent {
                val worker = try {
                    KNodeCluster.fork(mapOf("KNODE_TEST_TAG" to "yes"))
                } catch (_: KNodeUnsupportedCapabilityException) {
                    return@withCurrent
                }
                assertTrue(worker.id > 0)
                assertEquals(worker.id, forkedId)
                assertSame(worker, KNodeCluster.workers[worker.id])
                worker.process.stdout?.onData { chunk -> stdoutText += chunk.toString() }
                worker.onMessage { msg -> ipcEcho = msg }
                worker.send("hello-cluster")
            }
            loop.run()
        } finally {
            forkDisp.dispose()
            exitDisp.dispose()
        }

        if (forkedId > 0) {
            assertEquals(0, exitedCode)
            assertTrue(stdoutText.contains("cluster-worker-$forkedId"))
            assertEquals("hello-cluster", ipcEcho)
            assertTrue(KNodeCluster.workers.isEmpty())
        }
    }
}
