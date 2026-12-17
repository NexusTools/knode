package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("AppleChildProcessIpc")
val appleChildProcessIpcSuite = jestSuite("AppleChildProcessIpc") {
    describe("AppleChildProcessIpc") {
        it("posixSocketpairIpcEchoesAcrossForkedChildAndRejectsAfterDisconnect") {
            if (KNodeProcess.platform != "darwin") return@it
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var echoed: Any? = null
            var disconnected = false
            var closeCode: Int? = -1
            var afterDisconnectErr: KNodeException? = null
            var childErr: Throwable? = null
            try {
                loop.withCurrent {
                    val child = try {
                        KNodeChildProcessModuleImpl.spawnWithIpc(
                            "/bin/sh",
                            listOf("-c", "IFS= read -r LINE <&3 && printf '%s\\n' \"\$LINE\" >&3"),
                            KNodeSpawnOptions()
                        )
                    } catch (_: KNodeUnsupportedCapabilityException) {
                        return@withCurrent
                    }
                    expect(child.connected).toBe(true)
                    child.onError { childErr = it }
                    child.onMessage { msg ->
                        echoed = msg
                        child.disconnect()
                        try {
                            child.send("after-disconnect")
                        } catch (err: KNodeException) {
                            afterDisconnectErr = err
                        }
                    }
                    child.onDisconnect { disconnected = true }
                    child.onClose { code, _ -> closeCode = code }
                    expect(child.send(mapOf("msg" to "posix-ipc-ok", "n" to 7))).toBe(true)
                }
                loop.run()
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
            expect(childErr).toBeNull()
            expect(disconnected).toBe(true)
            expect(closeCode).toBe(0)
            expect(afterDisconnectErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")
            @Suppress("UNCHECKED_CAST")
            val m = echoed as? Map<String, Any?>
            expect(m?.get("msg")).toBe("posix-ipc-ok")
            expect(m?.get("n")).toBe(7)
        }
    }
}
