package com.nexustools.knode.modules.cluster

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeClusterSettings

@JestSuite("LinuxClusterIpc")
val linuxClusterIpcSuite = jestSuite("LinuxClusterIpc") {
    describe("LinuxClusterIpc") {
        it("clusterForkSpeaksBidirectionalIpcOverFd3") {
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
                    val w = KNodeCluster.fork()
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
                    expect(w.send("cluster-linux-ping")).toBe(true)
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
            expect(reply).toBe("cluster-linux-ping")
            expect(exitCode).toBe(0)
            expect(afterErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
        }
    }
}
