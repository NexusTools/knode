package com.nexustools.knode.modules.cluster

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("AppleClusterIpc")
val appleClusterIpcSuite = jestSuite("AppleClusterIpc") {
    describe("AppleClusterIpc") {
        it("clusterForkSpeaksBidirectionalIpcOverFd3") {
            if (KNodeProcess.platform != "darwin") return@it
            KNodeCluster.setupPrimary(
                KNodeClusterSettings(
                    exec = "/bin/sh",
                    args = listOf("-c", "IFS= read -r L <&3 && printf '%s\\n' \"\$L\" >&3")
                )
            )
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            var reply: Any? = null
            var exitCode: Int? = -1
            var afterErr: KNodeException? = null
            try {
                loop.withCurrent {
                    val w = try {
                        KNodeCluster.fork()
                    } catch (_: KNodeUnsupportedCapabilityException) {
                        return@withCurrent
                    }
                    w.onMessage { msg ->
                        reply = msg
                        w.disconnect()
                        try {
                            w.send("late")
                        } catch (err: KNodeException) {
                            afterErr = err
                        }
                    }
                    w.onExit { code, _ -> exitCode = code }
                    expect(w.send("cluster-apple-ping")).toBe(true)
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
            expect(reply).toBe("cluster-apple-ping")
            expect(exitCode).toBe(0)
            expect(afterErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
        }
    }
}
