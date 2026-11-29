package com.nexustools.knode.websockets.client

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers
import com.nexustools.knode.websockets.common.WsException

/**
 * Browser `window.WebSocket` adapter used when running in a browser target where raw sockets
 * are unavailable.
 */
internal class WebSocketBrowserTransport(
    private val url: String,
    private val options: WebSocketClientOptions,
    private val loop: KNodeEventLoop,
    private val callbacks: WebSocketTransportCallbacks
) : WebSocketTransport {
    private var handle: WsBrowserSocketHandle? = null
    private var negotiatedProtocol: String? = null
    private var negotiatedExtensions: String? = null
    private var closeResolvers: KNodePromiseResolvers<Unit>? = null
    private var opened = false

    override val protocol: String?
        get() = handle?.protocol ?: negotiatedProtocol

    override val extensions: String?
        get() = handle?.extensions ?: negotiatedExtensions

    override val bufferedAmount: Long
        get() = handle?.bufferedAmount ?: 0L

    override val responseHeaders: Map<String, String>
        get() = emptyMap()

    override val statusCode: Int
        get() = if (opened) 101 else 0

    override fun connect() {
        val parsed = try {
            URL(url)
        } catch (t: Throwable) {
            val err = WsException("Invalid WebSocket URL '$url': ${t.message}", code = "ERR_WS_INVALID_URL", cause = t)
            loop.enqueuePendingCallback {
                callbacks.onError(err)
                callbacks.onClose(1006, err.message, false)
            }
            return
        }
        val scheme = parsed.protocol.lowercase()
        if (scheme != "ws:" && scheme != "wss:" && scheme != "http:" && scheme != "https:") {
            val err = WsException("Unsupported WebSocket URL scheme '$scheme' in '$url'", code = "ERR_WS_INVALID_URL")
            loop.enqueuePendingCallback {
                callbacks.onError(err)
                callbacks.onClose(1006, err.message, false)
            }
            return
        }

        val h = try {
            WebSocketBrowserBridge.openBrowserWebSocket(
                url = url,
                protocols = options.protocols,
                onOpen = { proto, ext ->
                    opened = true
                    negotiatedProtocol = proto
                    negotiatedExtensions = ext
                    loop.enqueuePendingCallback {
                        callbacks.onOpen(proto, 101, emptyMap())
                    }
                },
                onText = { txt ->
                    loop.enqueuePendingCallback {
                        callbacks.onText(txt)
                    }
                },
                onBinary = { bytes ->
                    loop.enqueuePendingCallback {
                        callbacks.onBinary(bytes)
                    }
                },
                onClose = { code, reason, wasClean ->
                    loop.enqueuePendingCallback {
                        closeResolvers?.resolve(Unit)
                        callbacks.onClose(code, reason, wasClean)
                    }
                },
                onError = { err ->
                    loop.enqueuePendingCallback {
                        callbacks.onError(err)
                    }
                }
            )
        } catch (t: Throwable) {
            loop.enqueuePendingCallback {
                callbacks.onError(t)
                callbacks.onClose(1006, t.message ?: "", false)
            }
            return
        }
        handle = h
    }

    override fun sendText(text: String): KNodePromise<Unit> {
        val h = handle ?: return KNodePromise.reject(
            WsException("Browser WebSocket is not connected", code = "ERR_WS_NOT_OPEN"),
            loop
        )
        return try {
            h.sendText(text)
            KNodePromise.resolve(Unit, loop)
        } catch (t: Throwable) {
            KNodePromise.reject(t, loop)
        }
    }

    override fun sendBinary(data: ByteArray): KNodePromise<Unit> {
        val h = handle ?: return KNodePromise.reject(
            WsException("Browser WebSocket is not connected", code = "ERR_WS_NOT_OPEN"),
            loop
        )
        return try {
            h.sendBinary(data)
            KNodePromise.resolve(Unit, loop)
        } catch (t: Throwable) {
            KNodePromise.reject(t, loop)
        }
    }

    override fun ping(data: ByteArray): KNodePromise<Unit> =
        KNodePromise.reject(
            WsException("Browser WebSocket API does not expose explicit control ping frames", code = "ERR_WS_UNSUPPORTED_CONTROL_FRAME"),
            loop
        )

    override fun pong(data: ByteArray): KNodePromise<Unit> =
        KNodePromise.reject(
            WsException("Browser WebSocket API does not expose explicit control pong frames", code = "ERR_WS_UNSUPPORTED_CONTROL_FRAME"),
            loop
        )

    override fun close(code: Int, reason: String): KNodePromise<Unit> {
        val existing = closeResolvers
        if (existing != null) return existing.promise
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        closeResolvers = resolvers
        val h = handle
        if (h == null) {
            resolvers.resolve(Unit)
            return resolvers.promise
        }
        try {
            h.close(code, reason)
        } catch (t: Throwable) {
            resolvers.reject(t)
        }
        return resolvers.promise
    }

    override fun terminate() {
        handle?.terminate()
        closeResolvers?.resolve(Unit)
    }
}
