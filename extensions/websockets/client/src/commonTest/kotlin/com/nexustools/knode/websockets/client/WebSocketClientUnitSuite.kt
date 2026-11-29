package com.nexustools.knode.websockets.client

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.websockets.common.WsReadyState

val webSocketClientUnitSuite: JestSuiteNode = jestSuite("WebSocketClientUnitSuite") {
    describe("options validation and message wrappers") {
        it("validates invalid option bounds eagerly") {
            expect { WebSocketClientOptions(maxPayloadBytes = 0L) }.toThrow("maxPayloadBytes")
            expect { WebSocketClientOptions(fragmentThresholdBytes = -1) }.toThrow("fragmentThresholdBytes")
            expect { WebSocketClientOptions(handshakeTimeoutMs = -5L) }.toThrow("handshakeTimeoutMs")
            expect { WebSocketClientOptions(highWaterMarkBytes = 0) }.toThrow("highWaterMarkBytes")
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

    describe("client initial state and fail-fast connection validation") {
        it("rejects blank URL and unsupported URL scheme cleanly") {
            val blankClient = WebSocketClient("")
            expect(blankClient.readyState).toBe(WsReadyState.CONNECTING)
            expect.suspending { blankClient.connectAwait() }.rejects.toThrow("blank")

            val badSchemeClient = WebSocketClient("ftp://localhost:21/ws")
            var capturedError: Throwable? = null
            badSchemeClient.onError { err -> capturedError = err }
            expect.suspending { badSchemeClient.connectAwait() }.rejects.toThrow("Unsupported WebSocket URL scheme")
            expect(capturedError).toBeNotNull()
            expect(badSchemeClient.readyState).toBe(WsReadyState.CLOSED)
        }
    }
}
