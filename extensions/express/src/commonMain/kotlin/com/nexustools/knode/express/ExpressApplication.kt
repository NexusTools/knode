package com.nexustools.knode.express

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.https.KNodeHttps
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Top-level Express application extending [ExpressRouter] with settings, view engines,
 * application locals, HTTP/HTTPS server lifecycle, and default 404/500 termination.
 */
open class ExpressApplication : ExpressRouter() {
    val settings: MutableMap<String, Any?> = linkedMapOf(
        "env" to "development",
        "x-powered-by" to true,
        "case sensitive routing" to false,
        "strict routing" to false,
        "views" to "./views"
    )
    val locals: MutableMap<String, Any?> = LinkedHashMap()
    var mountpath: String = "/"

    private val engines = LinkedHashMap<String, ExpressViewEngine>()
    private var server: KNodeHttpServer? = null
    private val dispatchScope = CoroutineScope(Dispatchers.Unconfined)

    fun set(key: String, value: Any?): ExpressApplication {
        settings[key] = value
        return this
    }

    fun getSetting(key: String): Any? = settings[key]

    fun enable(key: String): ExpressApplication {
        settings[key] = true
        return this
    }

    fun disable(key: String): ExpressApplication {
        settings[key] = false
        return this
    }

    fun enabled(key: String): Boolean = settings[key] == true

    fun disabled(key: String): Boolean = !enabled(key)

    fun engine(ext: String, viewEngine: ExpressViewEngine): ExpressApplication {
        engines[ext.trimStart('.').lowercase()] = viewEngine
        return this
    }

    fun getEngine(ext: String): ExpressViewEngine? =
        engines[ext.trimStart('.').lowercase()]

    fun listen(
        port: Int,
        host: String = "0.0.0.0",
        listeningListener: (() -> Unit)? = null
    ): KNodeHttpServer {
        val httpServer = KNodeHttp.createServer { rawReq, rawRes ->
            dispatchIncoming(rawReq, rawRes, secure = false)
        }
        server = httpServer
        httpServer.listen(port, host) {
            NullLogger.info("Express", "HTTP server listening on http://$host:$port")
            listeningListener?.invoke()
        }
        return httpServer
    }

    fun listenTls(
        tlsOptions: KNodeTlsOptions,
        port: Int,
        host: String = "0.0.0.0",
        listeningListener: (() -> Unit)? = null
    ): KNodeHttpServer {
        val httpsServer = KNodeHttps.createServer(KNodeHttpsServerOptions(tls = tlsOptions)) { rawReq, rawRes ->
            dispatchIncoming(rawReq, rawRes, secure = true)
        }
        server = httpsServer
        httpsServer.listen(port, host) {
            NullLogger.info("Express", "HTTPS server listening on https://$host:$port")
            listeningListener?.invoke()
        }
        return httpsServer
    }

    fun close(): KNodePromise<Unit> {
        val active = server
        server = null
        return active?.close() ?: KNodePromise.resolve(Unit, KNodeEventLoop.current())
    }

    private fun dispatchIncoming(
        rawReq: KNodeHttpIncomingMessage,
        rawRes: KNodeHttpServerResponse,
        secure: Boolean
    ) {
        val req = ExpressRequest(rawReq, app = this, secure = secure)
        val res = ExpressResponse(rawRes, app = this)
        if (enabled("x-powered-by")) {
            res.set("X-Powered-By", "knode-express")
        }
        dispatchScope.launch {
            handle(req, res, ExpressNext { err ->
                if (res.headersSent) return@ExpressNext
                if (err != null) {
                    val statusCode = if (err is ExpressException) err.statusCode else 500
                    NullLogger.error("Express", "Unhandled error for ${req.method} ${req.originalUrl}: ${err.message}")
                    res.status(statusCode).type("text").send(err.message ?: ExpressStatusCodes.phrase(statusCode))
                } else {
                    res.status(404).type("text").send("Cannot ${req.method} ${req.path}")
                }
            })
        }
    }
}
