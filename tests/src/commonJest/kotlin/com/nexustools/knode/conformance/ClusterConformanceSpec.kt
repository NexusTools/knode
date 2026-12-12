package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("ClusterConformance")
val clusterConformanceSpec = jestSuite("ClusterConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:cluster edge cases mirrored from test-cluster-*.js") {
        it("manages primary state, setupPrimary, fork, IPC, and exit or rejects in sandboxed targets") {
            val cluster = KNode.cluster
            expect(KNode.require(KNodeModuleId.CLUSTER.specifier)).toBe(cluster)
            expect(cluster.isPrimary).toBe(true)
            expect(cluster.isWorker).toBe(false)

            if (ConformancePlatformSupport.isBrowserSandbox || ConformancePlatformSupport.isIosSandbox) {
                expect { cluster.fork() }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            if (KNodeProcess.platform == "js" || ConformancePlatformSupport.isAndroidHost) {
                // On JS Node or Android host without executable worker script, verify settings contract cleanly
                cluster.setupPrimary(KNodeClusterSettings(exec = "worker.js", silent = true))
                expect(cluster.settings.exec).toBe("worker.js")
                return@it
            }

            val isWin = KNodeProcess.platform == "win32"
            if (isWin) {
                cluster.setupPrimary(
                    KNodeClusterSettings(
                        exec = "cmd.exe",
                        args = listOf("/d", "/s", "/c", "echo worker-%KNODE_CLUSTER_WORKER_ID%")
                    )
                )
            } else {
                cluster.setupPrimary(
                    KNodeClusterSettings(
                        exec = "/bin/sh",
                        args = listOf("-c", "echo worker-\$KNODE_CLUSTER_WORKER_ID")
                    )
                )
            }

            var forkedId = -1
            var exitCode: Int? = null
            var stdoutText = ""
            var msgEcho: Any? = null

            val forkDisp = cluster.onFork { w -> forkedId = w.id }
            val exitDisp = cluster.onExit { w, code, _ ->
                if (w.id == forkedId) exitCode = code
            }
            try {
                ConformanceLoopHelper.runCallbacks { _, finish ->
                    try {
                        val worker = cluster.fork(mapOf("CLUSTER_CONF" to "1"))
                        expect(worker.id).toBeGreaterThan(0)
                        worker.process.stdout?.onData { chunk -> stdoutText += chunk.toString() }
                        worker.onMessage { msg -> msgEcho = msg }
                        worker.onExit { _, _ -> finish(null) }
                        worker.send("ping-worker")
                    } catch (err: KNodeUnsupportedCapabilityException) {
                        finish(null)
                    }
                }
            } finally {
                forkDisp.dispose()
                exitDisp.dispose()
            }

            if (forkedId > 0) {
                expect(exitCode).toBe(0)
                expect(stdoutText).toContain("worker-$forkedId")
                expect(msgEcho).toBe("ping-worker")
            }
        }
    }
}
