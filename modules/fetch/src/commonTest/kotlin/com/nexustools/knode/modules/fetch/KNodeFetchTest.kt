package com.nexustools.knode.modules.fetch

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.zlib.KNodeZlib
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeFetchTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun fetchHandlesRedirectsGzipDecompressionPostBodyAndClone() {
        KNodeModuleRegistry.registerProvider(KNodeFetchModuleProvider)
        assertSame(KNodeFetch, KNode.fetch)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.FETCH))

        if (!KNodeFetch.isNativeBackend()) {
            return
        }

        val hdrs = KNodeFetch.createHeaders(mapOf("X-Custom" to "one"))
        hdrs.append("x-custom", "two")
        assertTrue(hdrs.has("X-CUSTOM"))
        assertEquals("one, two", hdrs.get("x-custom"))

        val server = KNodeHttp.createServer { req, res ->
            val path = req.url ?: "/"
            val chunks = mutableListOf<String>()
            req.onData { buf -> chunks.add(buf.toString()) }
            req.onEnd {
                when (path) {
                    "/redirect" -> {
                        res.writeHead(302, headers = mapOf("Location" to "/target"))
                        res.end()
                    }
                    "/target" -> {
                        val gz = KNodeZlib.gzipSync(KNodeBuffer.from("fetched-gzip-ok"))
                        res.writeHead(
                            200,
                            headers = mapOf(
                                "Content-Encoding" to "gzip",
                                "Content-Length" to gz.length.toString()
                            )
                        )
                        res.end(gz)
                    }
                    "/echo" -> {
                        res.writeHead(200)
                        res.end(KNodeBuffer.from("${req.method}:${req.headers["x-tag"]}:${chunks.joinToString("")}"))
                    }
                    else -> {
                        res.writeHead(404)
                        res.end(KNodeBuffer.from("not-found"))
                    }
                }
            }
        }

        val loop = KNodeEventLoop.current()
        var redirectedFlag = false
        var finalUrl = ""
        var clonedText1 = ""
        var clonedText2 = ""
        var postText = ""
        var manualStatus = 0
        var failure: Throwable? = null

        loop.withCurrent {
            server.listen(0, "127.0.0.1") {
                val port = server.address()!!.port
                val baseUrl = "http://127.0.0.1:$port"
                var pending = 3

                fun doneOne() {
                    pending--
                    if (pending == 0) server.close()
                }

                KNodeFetch.fetch("$baseUrl/redirect").thenCompose { resp ->
                    assertTrue(resp.ok)
                    redirectedFlag = resp.redirected
                    finalUrl = resp.url
                    val clone = resp.clone()
                    resp.text().thenCompose { t1 ->
                        clonedText1 = t1
                        assertTrue(resp.bodyUsed)
                        clone.text().then { t2 ->
                            clonedText2 = t2
                            doneOne()
                        }
                    }
                }.catchError { err ->
                    failure = err
                    doneOne()
                }

                KNodeFetch.fetch(
                    "$baseUrl/echo",
                    KNodeFetchRequestInit(
                        method = "POST",
                        headers = mapOf("X-Tag" to "fetch-post"),
                        body = KNodeBuffer.from("payload-body")
                    )
                ).thenCompose { resp ->
                    resp.text().then { t ->
                        postText = t
                        doneOne()
                    }
                }.catchError { err ->
                    failure = err
                    doneOne()
                }

                KNodeFetch.fetch(
                    "$baseUrl/redirect",
                    KNodeFetchRequestInit(redirect = "manual")
                ).then { resp ->
                    manualStatus = resp.status
                    assertFalse(resp.redirected)
                    doneOne()
                }.catchError { err ->
                    failure = err
                    doneOne()
                }
            }
            server.onError { err ->
                failure = err
                server.close()
            }
        }
        loop.run()

        failure?.let { throw it }
        assertTrue(redirectedFlag)
        assertTrue(finalUrl.endsWith("/target"))
        assertEquals("fetched-gzip-ok", clonedText1)
        assertEquals("fetched-gzip-ok", clonedText2)
        assertEquals("POST:fetch-post:payload-body", postText)
        assertEquals(302, manualStatus)
    }
}
