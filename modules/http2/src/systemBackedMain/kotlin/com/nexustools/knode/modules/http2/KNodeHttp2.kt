package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.model.KNodeNetConnectOptions
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.modules.tls.KNodeTls

/**
 * Built-in `node:http2` module backed by [SystemHttp2WireBridge], [KNodeNet], and [KNodeTls].
 */
actual object KNodeHttp2 : KNodeHttp2Module {
    private val wireFactory = SystemHttp2WireBridge()

    internal actual fun isNativeBackend(): Boolean = true

    override val constants: KNodeHttp2Constants
        get() = KNodeHttp2Constants

    override fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions,
        listener: ((KNodeHttp2ClientSession) -> Unit)?
    ): KNodeHttp2ClientSession {
        val parsed = Http2UrlParser.parse(authority)
        val session = Http2ClientSession(
            wireCodec = wireFactory.createCodec(options.settings),
            initialSettings = options.settings,
            defaultScheme = parsed.scheme,
            defaultAuthority = parsed.authorityHeader
        )
        if (listener != null) {
            session.on("connect", KNodeEventListener { listener(session) })
        }
        val socket = if (parsed.scheme == "https" || options.tls != null) {
            val baseTls = options.tls ?: KNodeTlsConnectOptions()
            val effectiveSni = when {
                baseTls.servername == null -> parsed.host
                baseTls.servername == "127.0.0.1" && parsed.host != "127.0.0.1" -> parsed.host
                else -> baseTls.servername
            }
            val alpn = if (baseTls.alpnProtocols.isEmpty()) listOf("h2") else baseTls.alpnProtocols
            KNodeTls.connect(
                baseTls.copy(
                    port = parsed.port,
                    host = parsed.host,
                    servername = effectiveSni,
                    alpnProtocols = alpn
                )
            ) {
                session.emit("connect", session)
            }
        } else {
            KNodeNet.connect(KNodeNetConnectOptions(port = parsed.port, host = parsed.host)) {
                session.emit("connect", session)
            }
        }
        session.attachSocket(socket)
        return session
    }

    override fun createServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server {
        val netServer = KNodeNet.createServer()
        val server = Http2Server(netServer, wireFactory, options)
        if (onRequestHandler != null) {
            server.onStream(onRequestHandler)
        }
        return server
    }

    override fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server {
        val baseTls = options.tls ?: KNodeTlsOptions()
        val alpn = if (baseTls.alpnProtocols.isEmpty()) {
            if (options.allowHTTP1) listOf("h2", "http/1.1") else listOf("h2")
        } else {
            baseTls.alpnProtocols
        }
        val tlsServer = KNodeTls.createServer(baseTls.copy(alpnProtocols = alpn), null)
        val server = Http2Server(tlsServer, wireFactory, options)
        if (onRequestHandler != null) {
            server.onStream(onRequestHandler)
        }
        return server
    }
}
