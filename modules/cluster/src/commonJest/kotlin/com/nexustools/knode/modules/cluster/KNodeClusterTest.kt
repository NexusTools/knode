package com.nexustools.knode.modules.cluster

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeCluster")
val knodeClusterSuite = jestSuite("KNodeCluster") {
    describe("KNodeCluster") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("primaryForksWorkerTracksLifecycleAndEmitsExit") {
            KNodeModuleRegistry.registerProvider(KNodeClusterModuleProvider)
            expect(KNode.cluster).toBe(KNodeCluster)
            expect(KNode.isModuleLoaded(KNodeModuleId.CLUSTER)).toBe(true)

            if (!KNodeCluster.isNativeBackend()) {
                return@it
            }

            expect(KNodeCluster.isPrimary).toBe(true)
            expect(KNodeCluster.isWorker).toBe(false)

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

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            try {
                loop.withCurrent {
                    val worker = try {
                        KNodeCluster.fork(mapOf("KNODE_TEST_TAG" to "yes"))
                    } catch (_: KNodeUnsupportedCapabilityException) {
                        return@withCurrent
                    }
                    expect(worker.id).toBeGreaterThan(0)
                    expect(forkedId).toBe(worker.id)
                    expect(KNodeCluster.workers[worker.id]).toBe(worker)
                    worker.process.stdout?.onData { chunk -> stdoutText += chunk.toString() }
                    worker.onMessage { msg -> ipcEcho = msg }
                    worker.send("hello-cluster")
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
                forkDisp.dispose()
                exitDisp.dispose()
            }

            if (forkedId > 0) {
                expect(exitedCode).toBe(0)
                expect(stdoutText).toContain("cluster-worker-$forkedId")
                expect(ipcEcho).toBe("hello-cluster")
                expect(KNodeCluster.workers.isEmpty()).toBe(true)
            }
        }
    }
}
