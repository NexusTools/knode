package com.nexustools.knode.modules.cluster

import com.nexustools.knode.jvm.KNodeJvmRuntime
import com.nexustools.knode.loop.KNodeEventLoop

object JvmClusterWorkerChildMain {
    @JvmStatic
    fun main(args: Array<String>) {
        val loop = KNodeEventLoop()
        KNodeJvmRuntime.install(loop)
        val prev = KNodeEventLoop.setCurrent(loop)
        try {
            loop.withCurrent {
                check(KNodeCluster.isWorker) { "Expected KNodeCluster.isWorker == true" }
                val w = KNodeCluster.worker ?: error("Expected non-null KNodeCluster.worker")
                check(w.isConnected()) { "Expected worker IPC channel to be connected" }
                w.onMessage { msg ->
                    w.send(mapOf("workerId" to w.id, "received" to msg))
                }
            }
            loop.run()
        } finally {
            KNodeEventLoop.setCurrent(prev)
        }
    }
}
