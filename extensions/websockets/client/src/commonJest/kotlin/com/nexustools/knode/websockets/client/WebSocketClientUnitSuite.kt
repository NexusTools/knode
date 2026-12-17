package com.nexustools.knode.websockets.client

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.websockets.common.WsReadyState

@JestSuite
val webSocketClientUnitSuite: JestSuiteNode = jestSuite("WebSocketClientUnitSuite") {
    describe("options validation and message wrappers") {
        it("validates invalid option bounds eagerly") {
            expect { WebSocketClientOptions(maxPayloadBytes = 0L) }.toThrow("maxPayloadBytes")
            expect { WebSocketClientOptions(fragmentThresholdBytes = -1) }.toThrow("fragmentThresholdBytes")
            expect { WebSocketClientOptions(handshakeTimeoutMs = -5L) }.toThrow("handshakeTimeoutMs")
            expect { WebSocketClientOptions(closeTimeoutMs = -1L) }.toThrow("closeTimeoutMs")
            expect { WebSocketClientOptions(highWaterMarkBytes = 0) }.toThrow("highWaterMarkBytes")
            expect(WebSocketClientOptions(pingIntervalMs = 0L, pingTimeoutMs = 0L, maxRedirects = 0).maxRedirects).toBe(0)
        }

        it("creates text and binary WebSocketMessage instances cleanly") {
            val txt = WebSocketMessage.text("hello")
            expect(txt.isBinary).toBe(false)
            expect(txt.asText()).toBe("hello")

            val bin = WebSocketMessage.binary(byteArrayOf(0x01, 0x02, 0x03))
            expect(bin.isBinary).toBe(true)
            expect(bin.asByteArray().contentEquals(byteArrayOf(0x01, 0x02, 0x03))).toBe(true)
            expect(bin.data).toEqual(KNodeBuffer.wrap(byteArrayOf(0x01, 0x02, 0x03)))
        }
    }

    describe("client initial state and fail-fast pre-open validation") {
        it("rejects blank URL, bad scheme, and pre-open send/ping/pong calls cleanly") {
            val blankClient = WebSocketClient("")
            expect(blankClient.readyState).toBe(WsReadyState.CONNECTING)
            expect(blankClient.isOpen).toBe(false)
            expect(blankClient.bufferedAmount).toBe(0L)
            expect(blankClient.protocol).toBeNull()
            expect(blankClient.extensions).toBeNull()
            expect(blankClient.handshakeStatusCode).toBe(0)
            expect(blankClient.responseHeaders).toEqual(emptyMap<String, String>())

            expect.suspending { blankClient.connectAwait() }.rejects.toThrow("blank")
            expect.suspending { blankClient.sendAwait("hi") }.rejects.toThrow("not open")
            expect.suspending { blankClient.sendAwait(byteArrayOf(1, 2)) }.rejects.toThrow("not open")
            expect.suspending { blankClient.sendAwait(KNodeBuffer.from("buf"), isBinary = false) }.rejects.toThrow("not open")
            expect.suspending { blankClient.ping().await() }.rejects.toThrow("not open")
            expect.suspending { blankClient.pong().await() }.rejects.toThrow("not open")

            val badSchemeClient = WebSocketClient("ftp://localhost:21/ws", protocols = listOf("chat"))
            expect(badSchemeClient.options.protocols).toEqual(listOf("chat"))
            var capturedError: Throwable? = null
            badSchemeClient.onError { err -> capturedError = err }
            expect.suspending { badSchemeClient.connectAwait() }.rejects.toThrow("Unsupported WebSocket URL scheme")
            expect(capturedError).toBeNotNull()
            expect(badSchemeClient.readyState).toBe(WsReadyState.CLOSED)
            // Idempotent close after already CLOSED
            badSchemeClient.closeAwait()
            expect(badSchemeClient.readyState).toBe(WsReadyState.CLOSED)
        }

        it("supports closing before connect starts and terminate()") {
            val client = WebSocketClient("ws://127.0.0.1:1/never")
            var closed = false
            client.onClose { code, reason, clean ->
                closed = true
                expect(code).toBe(1000)
                expect(reason).toBe("aborted")
                expect(clean).toBe(false)
            }
            client.closeAwait(1000, "aborted")
            expect(closed).toBe(true)
            expect(client.readyState).toBe(WsReadyState.CLOSED)
            client.terminate()
            expect(client.readyState).toBe(WsReadyState.CLOSED)
            expect.suspending { client.sendAwait("after-close") }.rejects.toThrow("WebSocket is not open")
            expect.suspending { client.ping().await() }.rejects.toThrow("WebSocket is not open")
            expect.suspending { client.pong().await() }.rejects.toThrow("WebSocket is not open")

            val emptyHostClient = WebSocketClient("ws://")
            expect.suspending { emptyHostClient.connectAwait() }.rejects.toThrow("Invalid WebSocket URL")

            val httpsBadPort = WebSocketClient("wss://example.com:notaport/chat")
            expect.suspending { httpsBadPort.connectAwait() }.rejects.toThrow("Invalid WebSocket URL")
        }
    }
}
