package com.nexustools.knode.modules.http2

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeHttp2Test {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun http2UrlParserCoversIpv4Ipv6DefaultPortsAndErrors() {
        val p1 = Http2UrlParser.parse("http://example.com/path")
        assertEquals("http", p1.scheme)
        assertEquals("example.com", p1.host)
        assertEquals(80, p1.port)
        assertEquals("example.com", p1.authorityHeader)

        val p2 = Http2UrlParser.parse("https://user@[2001:db8::1]:8443/api")
        assertEquals("https", p2.scheme)
        assertEquals("2001:db8::1", p2.host)
        assertEquals(8443, p2.port)
        assertEquals("[2001:db8::1]:8443", p2.authorityHeader)

        assertFailsWith<KNodeException> { Http2UrlParser.parse("http://[2001:db8::1") }
        assertFailsWith<KNodeException> { Http2UrlParser.parse("http://host:bad/") }
        assertFailsWith<KNodeException> { Http2UrlParser.parse("http://:8080/") }
    }

    @Test
    fun h2cServerMultiplexesConcurrentStreamsTrailersPingGoawayAndRstStream() {
        KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
        assertSame(KNodeHttp2, KNode.http2)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.HTTP2))

        if (!KNodeHttp2.isNativeBackend()) {
            assertFailsWith<KNodeModuleNotEnabledException> { KNodeHttp2.createServer() }
            assertFailsWith<KNodeModuleNotEnabledException> { KNodeHttp2.connect("http://127.0.0.1:80") }
            return
        }

        val server = KNodeHttp2.createServer { stream, headers ->
            val path = headers[KNodeHttp2Constants.HTTP2_HEADER_PATH] ?: "/"
            val chunks = mutableListOf<String>()
            stream.onData { buf -> chunks.add(buf.toString()) }
            stream.onEnd {
                when (path) {
                    "/trailers" -> {
                        stream.respond(mapOf(":status" to "200"), endStream = false)
                        stream.write(KNodeBuffer.from("payload"))
                        stream.sendTrailers(mapOf("x-checksum" to "abc123"))
                    }
                    "/reset-me" -> {
                        stream.closeStream(8) // CANCEL
                    }
                    else -> {
                        stream.respond(
                            mapOf(
                                ":status" to "200",
                                "content-type" to "text/plain"
                            ),
                            endStream = false
                        )
                        stream.write(KNodeBuffer.from("h2:$path:${chunks.joinToString("")}"))
                        stream.end()
                    }
                }
            }
        }

        val loop = KNodeEventLoop()
        var status1 = ""
        var status2 = ""
        var body1 = ""
        var body2 = ""
        var trailersBody = ""
        var trailerChecksum: String? = null
        var rstClosed = false
        var goawayCode = -1
        var pingRtt = -1L
        var remoteSettingsSeen = false
        var remaining = 5
        var failure: Throwable? = null

        loop.withCurrent {
            server.listen(0, "127.0.0.1") {
                val port = server.address()!!.port
                val client = KNodeHttp2.connect("http://127.0.0.1:$port") { sess ->
                    sess.settings(KNodeHttp2Settings(maxConcurrentStreams = 16))
                    (sess as Http2Session).on("remoteSettings") { remoteSettingsSeen = true }
                    sess.on("goaway") { args ->
                        goawayCode = (args.getOrNull(0) as? Int) ?: -1
                    }

                    fun checkDone() {
                        remaining--
                        if (remaining == 0) {
                            sess.goaway(0)
                            sess.close().then { server.close() }
                        }
                    }

                    sess.ping().then { rtt ->
                        pingRtt = rtt
                        checkDone()
                    }.catchError { err -> failure = err }

                    val s1 = sess.request(mapOf(":method" to "POST", ":path" to "/one"), endStream = false)
                    s1.onResponseHeaders { hdrs, _ -> status1 = hdrs[":status"].orEmpty() }
                    s1.onData { buf -> body1 += buf.toString() }
                    s1.onEnd { checkDone() }
                    s1.end(KNodeBuffer.from("alpha"))

                    val s2 = sess.request(mapOf(":method" to "GET", ":path" to "/two"), endStream = true)
                    s2.onResponseHeaders { hdrs, _ -> status2 = hdrs[":status"].orEmpty() }
                    s2.onData { buf -> body2 += buf.toString() }
                    s2.onEnd { checkDone() }

                    val s3 = sess.request(mapOf(":method" to "GET", ":path" to "/trailers"), endStream = true)
                    s3.onData { buf -> trailersBody += buf.toString() }
                    s3.onTrailers { tr -> trailerChecksum = tr["x-checksum"] }
                    s3.onEnd { checkDone() }

                    val s4 = sess.request(mapOf(":method" to "GET", ":path" to "/reset-me"), endStream = true)
                    s4.onClose {
                        rstClosed = true
                        checkDone()
                    }
                }
                client.onError { err ->
                    failure = err
                    server.close()
                }
            }
            server.onError { err ->
                failure = err
                server.close()
            }
        }
        loop.run()

        failure?.let { throw it }
        assertEquals("200", status1)
        assertEquals("200", status2)
        assertEquals("h2:/one:alpha", body1)
        assertEquals("h2:/two:", body2)
        assertEquals("payload", trailersBody)
        assertEquals("abc123", trailerChecksum)
        assertTrue(rstClosed)
        assertTrue(pingRtt >= 0L)
        assertTrue(remoteSettingsSeen)
        assertTrue(goawayCode >= 0 || server.isDisposed)
    }

    @Test
    fun http2SessionHandlesClosedPingAndRefusedConnectionError() {
        KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
        if (!KNodeHttp2.isNativeBackend()) {
            assertFailsWith<KNodeModuleNotEnabledException> { KNodeHttp2.createSecureServer(KNodeHttp2ServerOptions()) }
            return
        }

        val loop = KNodeEventLoop()
        var closedPingErr: Throwable? = null
        var connectErr: Throwable? = null
        loop.withCurrent {
            val probe = KNodeHttp2.createServer()
            probe.listen(0, "127.0.0.1") {
                val unusedPort = probe.address()!!.port
                probe.close().then {
                    val client = KNodeHttp2.connect("http://127.0.0.1:$unusedPort")
                    client.onError { err ->
                        connectErr = err
                        client.ping().catchError { pErr ->
                            closedPingErr = pErr
                            -1L
                        }
                    }
                }
            }
        }
        loop.run()

        assertNotNull(connectErr)
        assertEquals("ERR_HTTP2_SESSION_CLOSED", (closedPingErr as? KNodeException)?.code)
    }
}
