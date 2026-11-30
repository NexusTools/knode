package com.nexustools.knode.socketio.client

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.socketio.common.EioCodec
import com.nexustools.knode.socketio.common.EioPacket
import com.nexustools.knode.websockets.client.WebSocketClient
import com.nexustools.knode.websockets.client.WebSocketClientOptions
import com.nexustools.knode.websockets.common.WsCloseCode

/**
 * Engine.IO v4 WebSocket transport layered over [WebSocketClient].
 */
internal class EngineIoWebSocketTransport(
    private val baseWsUrl: String,
    private val sid: String?,
    private val queryParams: Map<String, String>,
    private val headers: Map<String, String>,
    private val tlsOptions: KNodeTlsConnectOptions?,
    private val handshakeTimeoutMs: Long,
    private val loop: KNodeEventLoop,
    private val callbacks: EngineIoTransportCallbacks,
    private val onOpenedCallback: (() -> Unit)? = null
) : EngineIoTransport {
    override val name: String = "websocket"

    private var wsClient: WebSocketClient? = null
    private var openFlag = false
    private var closedFlag = false

    override val writable: Boolean
        get() = openFlag && !closedFlag

    override fun open() {
        if (closedFlag) return
        val fullUrl = buildWsUrl()
        val client = WebSocketClient(
            WebSocketClientOptions(
                url = fullUrl,
                headers = headers,
                handshakeTimeoutMs = handshakeTimeoutMs,
                tlsOptions = tlsOptions,
                loop = loop
            )
        )
        wsClient = client

        client.onOpen {
            openFlag = true
            onOpenedCallback?.invoke()
        }

        client.onMessage { msg ->
            if (closedFlag) return@onMessage
            val pkt = try {
                if (msg.isBinary) {
                    EioCodec.decodeBinaryPacket(msg.asByteArray())
                } else {
                    EioCodec.decodePacket(msg.asText())
                }
            } catch (t: Throwable) {
                callbacks.onError(t)
                return@onMessage
            }
            callbacks.onPacket(pkt)
        }

        client.onError { err ->
            if (!closedFlag) {
                callbacks.onError(err)
            }
        }

        client.onClose { code, reason, _ ->
            if (!closedFlag) {
                closedFlag = true
                openFlag = false
                callbacks.onClose("websocket close ($code: $reason)")
            }
        }

        client.connect().catchError {
            // Connection failures are already routed via client.onError / client.onClose
        }
    }

    override fun send(packets: List<EioPacket>) {
        val ws = wsClient ?: return
        if (!writable || packets.isEmpty()) return
        for (pkt in packets) {
            val bin = pkt.binaryData
            if (bin != null) {
                ws.send(bin)
            } else {
                ws.send(EioCodec.encodePacketToString(pkt))
            }
        }
        callbacks.onDrain()
    }

    override fun pause(onPaused: () -> Unit) {
        onPaused()
    }

    override fun close() {
        if (closedFlag) return
        closedFlag = true
        openFlag = false
        val ws = wsClient
        wsClient = null
        ws?.close(WsCloseCode.NORMAL_CLOSURE.code, "transport close")
        callbacks.onClose("transport close")
    }

    private fun buildWsUrl(): String {
        val urlObj = URL(baseWsUrl)
        for ((k, v) in queryParams) {
            urlObj.searchParams.set(k, v)
        }
        urlObj.searchParams.set("EIO", EioCodec.PROTOCOL_VERSION.toString())
        urlObj.searchParams.set("transport", "websocket")
        if (sid != null) {
            urlObj.searchParams.set("sid", sid)
        }
        return urlObj.href
    }
}
