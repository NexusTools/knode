package com.nexustools.knode.modules.http

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeHttpTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun httpUrlParserAndIncomingMessageHeaderAccumulationWork() {
        val p1 = HttpUrlParser.parse("http://example.com:80/a/b?x=1")
        assertEquals("http", p1.scheme)
        assertEquals("example.com", p1.host)
        assertEquals(80, p1.port)
        assertEquals("example.com", p1.hostHeader)
        assertEquals("/a/b?x=1", p1.targetPath)

        val p2 = HttpUrlParser.parse("https://user:pass@[2001:db8::1]:8443?q=2")
        assertEquals("https", p2.scheme)
        assertEquals("2001:db8::1", p2.host)
        assertEquals(8443, p2.port)
        assertEquals("[2001:db8::1]:8443", p2.hostHeader)
        assertEquals("/?q=2", p2.targetPath)

        val p3 = HttpUrlParser.parse("localhost:8080", defaultPort = 80)
        assertEquals("localhost", p3.host)
        assertEquals(8080, p3.port)
        assertEquals("/", p3.targetPath)

        assertFailsWith<KNodeException> { HttpUrlParser.parse("http://[2001:db8::1") }
        assertFailsWith<KNodeException> { HttpUrlParser.parse("http://example.com:notaport/") }
        assertFailsWith<KNodeException> { HttpUrlParser.parse("http://:8080/") }

        val msg = HttpIncomingMessage(
            httpVersion = "1.1",
            headerPairs = listOf(
                "X-Dup" to "one",
                "x-dup" to "two",
                "Set-Cookie" to "a=1",
                "set-cookie" to "b=2"
            ),
            method = "GET",
            url = "/test",
            statusCode = null,
            statusMessage = null
        )
        assertEquals("one, two", msg.headers["x-dup"])
        assertEquals("a=1\nb=2", msg.headers["set-cookie"])
        assertEquals(8, msg.rawHeaders.size)
        assertFalse(msg.complete)
        msg.markComplete()
        assertTrue(msg.complete)
    }

    @Test
    fun loopbackHttpServerHandlesGetChunkedPostHead204AndHeadersSentErrors() {
        KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
        assertSame(KNodeHttp, KNode.http)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.HTTP))

        if (!KNodeHttp.isNativeBackend()) {
            assertFailsWith<KNodeModuleNotEnabledException> { KNodeHttp.createServer() }
            assertFailsWith<KNodeModuleNotEnabledException> { KNodeHttp.request("http://127.0.0.1:80/") }
            return
        }

        assertEquals("OK", KNodeHttp.statusCodes[200])
        assertTrue(KNodeHttp.methods.contains("POST"))

        var headersSentErr: Throwable? = null
        val server = KNodeHttp.createServer { req, res ->
            val reqChunks = mutableListOf<String>()
            req.onData { chunk -> reqChunks.add(chunk.toString()) }
            req.onEnd {
                when (req.url) {
                    "/no-content" -> {
                        res.writeHead(204, headers = mapOf("X-Empty" to "true"))
                        res.end()
                    }
                    "/headers-sent-check" -> {
                        res.setHeader("X-Temp", "drop-me")
                        assertEquals("drop-me", res.getHeader("x-temp"))
                        res.removeHeader("X-Temp")
                        assertNull(res.getHeader("x-temp"))
                        res.statusCode = 200
                        res.statusMessage = "CustomOK"
                        res.write(KNodeBuffer.from("part1-"))
                        assertTrue(res.headersSent)
                        try {
                            res.setHeader("X-Late", "1")
                        } catch (err: KNodeException) {
                            headersSentErr = err
                        }
                        assertFailsWith<KNodeException> { res.removeHeader("X-Late") }
                        assertFailsWith<KNodeException> { res.statusCode = 500 }
                        assertFailsWith<KNodeException> { res.statusMessage = "Nope" }
                        assertFailsWith<KNodeException> { res.writeHead(500) }
                        res.end(KNodeBuffer.from("part2"))
                    }
                    else -> {
                        val payload = reqChunks.joinToString("")
                        res.statusCode = 201
                        res.setHeader("X-Echo-Method", req.method ?: "")
                        res.end(KNodeBuffer.from("${req.url}:$payload"))
                    }
                }
            }
        }

        val loop = KNodeEventLoop()
        var status = 0
        var headerVal: String? = null
        var bodyText = ""
        var status204 = 0
        var body204 = ""
        var headStatus = 0
        var headBody = ""
        var lateBody = ""
        var lateMsg = ""
        var remaining = 4
        var failure: Throwable? = null

        loop.withCurrent {
            server.listen(0, "127.0.0.1") {
                val port = server.address()!!.port
                fun doneOne() {
                    remaining--
                    if (remaining == 0) {
                        server.close()
                    }
                }

                // 1. Chunked POST
                val req = KNodeHttp.request(
                    url = "http://127.0.0.1:$port/api/items?q=1",
                    options = KNodeHttpRequestOptions(method = "POST")
                ) { resp ->
                    status = resp.statusCode ?: 0
                    headerVal = resp.headers["x-echo-method"]
                    resp.onData { buf -> bodyText += buf.toString() }
                    resp.onEnd { doneOne() }
                    resp.onError { err -> failure = err; server.close() }
                }
                req.setHeader("X-Temp-Req", "val")
                assertEquals("val", req.getHeader("x-temp-req"))
                req.removeHeader("X-Temp-Req")
                assertNull(req.getHeader("x-temp-req"))
                req.onError { err -> failure = err; server.close() }
                req.write("hello-")
                assertFailsWith<KNodeException> { req.setHeader("X-Late", "1") }
                assertFailsWith<KNodeException> { req.removeHeader("Host") }
                req.end(KNodeBuffer.from("http"))

                // 2. 204 No Content via KNodeHttp.get
                KNodeHttp.get("http://127.0.0.1:$port/no-content") { resp ->
                    status204 = resp.statusCode ?: 0
                    resp.onData { body204 += it.toString() }
                    resp.onEnd { doneOne() }
                }.onError { err -> failure = err; server.close() }

                // 3. HEAD request
                KNodeHttp.request(
                    url = "http://127.0.0.1:$port/head-test",
                    options = KNodeHttpRequestOptions(method = "HEAD")
                ) { resp ->
                    headStatus = resp.statusCode ?: 0
                    resp.onData { headBody += it.toString() }
                    resp.onEnd { doneOne() }
                }.also {
                    it.onError { err -> failure = err; server.close() }
                    it.end()
                }

                // 4. Headers-sent mutations check
                KNodeHttp.get("http://127.0.0.1:$port/headers-sent-check") { resp ->
                    lateMsg = resp.statusMessage.orEmpty()
                    resp.onData { lateBody += it.toString() }
                    resp.onEnd { doneOne() }
                }.onError { err -> failure = err; server.close() }
            }
            server.onError { err ->
                failure = err
                server.close()
            }
        }
        loop.run()

        failure?.let { throw it }
        assertEquals(201, status)
        assertEquals("POST", headerVal)
        assertEquals("/api/items?q=1:hello-http", bodyText)
        assertEquals(204, status204)
        assertEquals("", body204)
        assertEquals(201, headStatus)
        assertEquals("", headBody)
        assertEquals("CustomOK", lateMsg)
        assertEquals("part1-part2", lateBody)
        assertEquals("ERR_HTTP_HEADERS_SENT", (headersSentErr as? KNodeException)?.code)
    }

    @Test
    fun httpClientRequestHandlesAbortSignalTimeoutAndConnectionRefused() {
        KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
        if (!KNodeHttp.isNativeBackend()) {
            assertFailsWith<KNodeModuleNotEnabledException> { KNodeHttp.get("http://127.0.0.1:80/") }
            return
        }

        val loop = KNodeEventLoop()
        var preAbortedErr: Throwable? = null
        var timeoutFired = false
        var refusedErr: Throwable? = null

        loop.withCurrent {
            // 1. Pre-aborted AbortSignal
            val ctrl = KNodeAbortController()
            ctrl.abort(KNodeException("client-aborted", code = "ABORT_ERR"))
            val abortedReq = KNodeHttp.request(
                url = "http://127.0.0.1:1/never",
                options = KNodeHttpRequestOptions(signal = ctrl.signal)
            )
            abortedReq.onError { preAbortedErr = it }
            abortedReq.end()

            // 2. Request timeout callback
            val timeoutReq = KNodeHttp.request("http://127.0.0.1:1/timeout")
            timeoutReq.onError { /* ignore connection error */ }
            timeoutReq.setTimeout(5L) {
                timeoutFired = true
                timeoutReq.abort()
            }

            // 3. Connection refused against closed ephemeral port
            val probe = KNodeHttp.createServer()
            probe.listen(0, "127.0.0.1") {
                val unusedPort = probe.address()!!.port
                probe.close().then {
                    val req = KNodeHttp.get("http://127.0.0.1:$unusedPort/refused")
                    req.onError { refusedErr = it }
                }
            }
        }
        loop.run()

        assertNotNull(preAbortedErr)
        assertTrue(timeoutFired)
        assertNotNull(refusedErr)
    }
}
