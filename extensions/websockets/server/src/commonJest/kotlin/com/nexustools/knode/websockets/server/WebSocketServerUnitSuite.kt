package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.websockets.common.WsException

@JestSuite
val webSocketServerUnitSuite: JestSuiteNode = jestSuite("WebSocketServerUnitSuite") {
    describe("WebSocketServerOptions validation and attachment rules") {
        it("validates port, maxPayloadBytes, and fragmentThresholdBytes") {
            expect { WebSocketServerOptions(port = -1) }.toThrow("port")
            expect { WebSocketServerOptions(port = 70000) }.toThrow("port")
            expect { WebSocketServerOptions(maxPayloadBytes = 0L) }.toThrow("maxPayloadBytes")
            expect { WebSocketServerOptions(fragmentThresholdBytes = -2) }.toThrow("fragmentThresholdBytes")
        }

        it("creates WebSocketServerMessage text and binary wrappers") {
            val t = WebSocketServerMessage.text("hello")
            expect(t.isBinary).toBe(false)
            expect(t.asText()).toBe("hello")

            val b = WebSocketServerMessage.binary(byteArrayOf(7, 8, 9))
            expect(b.isBinary).toBe(true)
            expect(b.asByteArray().contentEquals(byteArrayOf(7, 8, 9))).toBe(true)
            expect(b.data).toEqual(KNodeBuffer.wrap(byteArrayOf(7, 8, 9)))
        }

        it("fails fast when attaching an httpServer without WsUpgradeEmitter support") {
            val noop = object : KNodeDisposable {
                override val isDisposed: Boolean = false
                override fun dispose() {}
            }
            val unsupportedServer = object : KNodeHttpServer {
                override val listening: Boolean = false
                override val isDisposed: Boolean = false
                override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?) = this
                override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?) = this
                override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                override fun address(): KNodeSocketAddress? = null
                override fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit) = noop
                override fun onListening(listener: () -> Unit) = noop
                override fun onError(listener: (Throwable) -> Unit) = noop
                override fun onClose(listener: () -> Unit) = noop
                override fun dispose() {}
            }

            expect {
                WebSocketServer(WebSocketServerOptions(httpServer = unsupportedServer))
            }.toThrow(WsException::class)
        }

        it("rejects listen() when noServer=true and supports no-op broadcast/close") {
            val noServer = WebSocketServer(WebSocketServerOptions(noServer = true))
            expect(noServer.listening).toBe(false)
            expect(noServer.address()).toBeNull()
            expect(noServer.clients).toEqual(emptySet<WebSocketConnection>())
            noServer.broadcast("nobody").await()
            noServer.broadcast(byteArrayOf(1, 2)).await()
            expect.suspending {
                noServer.listen().await()
            }.rejects.toThrow("noServer=true")
            noServer.closeAwait()
        }
    }
}
