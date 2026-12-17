package com.nexustools.knode.socketio.client

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import kotlinx.coroutines.delay

@JestSuite
val socketIoClientUnitSuite: JestSuiteNode = jestSuite("SocketIoClientUnitSuite") {
    describe("SocketIoClientOptions and backoff calculations") {
        it("validates backoff and timeout option ranges") {
            expect { SocketIoClientOptions(reconnectionDelayMs = -1L) }.toThrow("reconnectionDelayMs")
            expect { SocketIoClientOptions(reconnectionDelayMs = 2_000L, reconnectionDelayMaxMs = 1_000L) }.toThrow("reconnectionDelayMaxMs")
            expect { SocketIoClientOptions(randomizationFactor = 1.5) }.toThrow("randomizationFactor")
            expect { SocketIoClientOptions(timeoutMs = -1L) }.toThrow("timeoutMs")
        }

        it("merges headers and extraHeaders preserving precedence") {
            val opts = SocketIoClientOptions(
                headers = mapOf("X-A" to "1", "X-Shared" to "old"),
                extraHeaders = mapOf("X-Shared" to "new", "X-B" to "2")
            )
            expect(opts.mergedHeaders()).toEqual(
                mapOf("X-A" to "1", "X-Shared" to "new", "X-B" to "2")
            )
        }

        it("computes exponential backoff with randomizationFactor and max cap") {
            val manager = SocketIoManager(
                "http://127.0.0.1:9999",
                SocketIoClientOptions(
                    reconnectionDelayMs = 100L,
                    reconnectionDelayMaxMs = 500L,
                    randomizationFactor = 0.0
                )
            )
            expect(manager.computeReconnectDelayMs(1)).toBe(100L)
            expect(manager.computeReconnectDelayMs(2)).toBe(200L)
            expect(manager.computeReconnectDelayMs(3)).toBe(400L)
            expect(manager.computeReconnectDelayMs(4)).toBe(500L)

            val jitteredManager = SocketIoManager(
                "http://127.0.0.1:9999",
                SocketIoClientOptions(
                    reconnectionDelayMs = 1000L,
                    reconnectionDelayMaxMs = 5000L,
                    randomizationFactor = 0.5
                )
            )
            for (attempt in 1..4) {
                val delay = jitteredManager.computeReconnectDelayMs(attempt)
                expect(delay).toBeGreaterThanOrEqual(0L)
                expect(delay).toBeLessThanOrEqual(5000L)
            }
        }
    }

    describe("buffered vs volatile emits and namespace resolution") {
        it("drops volatile emits while disconnected without throwing and resolves namespace from URL") {
            val client = SocketIoClient(
                "http://127.0.0.1:19999/admin",
                SocketIoClientOptions(forceNew = true)
            )
            expect(client.defaultSocket.namespace).toBe("/admin")
            expect(client.isConnected).toBe(false)
            expect(client.defaultSocket.disconnected).toBe(true)
            expect(client.volatile().emit("ephemeral", "ignored")).toBe(false)

            client.emit("queued", "buffered-payload")
            expect.suspending {
                client.volatile().emitWithAckPromise("ephemeral-ack").await()
            }.rejects.toThrow(Regex("VOLATILE|not ready"))

            // Verify EngineIoClient falls back cleanly for unrecognized transports and closes cleanly
            val fallbackEngine = EngineIoClient(
                "http://127.0.0.1:19999",
                SocketIoClientOptions(transports = listOf("carrier-pigeon"))
            )
            var closeReason: String? = null
            fallbackEngine.onError { }
            fallbackEngine.onClose { reason, _ -> closeReason = reason }
            fallbackEngine.close()
            expect(closeReason).toBe("forced close")

            // Verify SocketIoClient multiplexing cache & dispose eviction
            val c1 = SocketIoClient("http://127.0.0.1:19998/ns1")
            val c2 = SocketIoClient("http://127.0.0.1:19998/ns2")
            expect(c1.manager === c2.manager).toBe(true)
            c1.dispose()
            expect(c1.isDisposed).toBe(true)
            val c3 = SocketIoClient("http://127.0.0.1:19998/ns3")
            expect(c3.manager !== c1.manager).toBe(true)
            c3.dispose()

            client.dispose()
        }
    }
}
