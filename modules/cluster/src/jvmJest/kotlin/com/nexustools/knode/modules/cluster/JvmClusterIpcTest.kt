package com.nexustools.knode.modules.cluster

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings

@JestSuite("JvmClusterIpc")
val jvmClusterIpcSuite = jestSuite("JvmClusterIpc") {
    describe("JvmClusterIpc") {
        it("clusterForkAndWorkerSelfCommunicateBidirectionallyOverRealIpc") {
            val javaBin = java.io.File(System.getProperty("java.home"), "bin/java").absolutePath
            val cpPath = System.getProperty("java.class.path")
            KNodeCluster.setupPrimary(
                KNodeClusterSettings(
                    exec = javaBin,
                    args = listOf("-cp", cpPath, JvmClusterWorkerChildMain::class.java.name)
                )
            )
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            var workerIdSeen = -1
            var reply: Any? = null
            var exitCode: Int? = -1
            var workerErr: Throwable? = null
            var childStderr = ""
            try {
                loop.withCurrent {
                    val w = KNodeCluster.fork()
                    workerIdSeen = w.id
                    w.process.stderr?.onData { chunk -> childStderr += chunk.toString() }
                    w.onError { workerErr = it }
                    w.onMessage { msg ->
                        reply = msg
                        w.disconnect()
                    }
                    w.onExit { code, _ -> exitCode = code }
                    expect(w.send("ping-from-primary")).toBe(true)
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
            if (workerErr != null || exitCode != 0) {
                throw IllegalStateException(
                    "Cluster worker failed (exitCode=$exitCode, err=${workerErr?.message}): $childStderr",
                    workerErr,
                )
            }
            expect(workerErr).toBeNull()
            expect(exitCode).toBe(0)
            @Suppress("UNCHECKED_CAST")
            val map = reply as? Map<String, Any?>
            expect(map?.get("workerId")).toBe(workerIdSeen)
            expect(map?.get("received")).toBe("ping-from-primary")
        }
    }
}
