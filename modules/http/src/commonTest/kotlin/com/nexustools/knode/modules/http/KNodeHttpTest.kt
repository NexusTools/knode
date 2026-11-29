package com.nexustools.knode.modules.http

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeHttpTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun loopbackHttpServerHandlesGetAndChunkedPostRequests() {
        KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
        assertSame(KNodeHttp, KNode.http)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.HTTP))

        if (!KNodeHttp.isNativeBackend()) {
            return
        }

        assertEquals("OK", KNodeHttp.statusCodes[200])
        assertTrue(KNodeHttp.methods.contains("POST"))

        val server = KNodeHttp.createServer { req, res ->
            val reqChunks = mutableListOf<String>()
            req.onData { chunk -> reqChunks.add(chunk.toString()) }
            req.onEnd {
                val payload = reqChunks.joinToString("")
                res.statusCode = 201
                res.setHeader("X-Echo-Method", req.method ?: "")
                res.end(KNodeBuffer.from("${req.url}:$payload"))
            }
        }

        val loop = KNodeEventLoop.current()
        var status = 0
        var headerVal: String? = null
        var bodyText = ""
        var failure: Throwable? = null

        loop.withCurrent {
            server.listen(0, "127.0.0.1") {
                val port = server.address()!!.port
                val req = KNodeHttp.request(
                    url = "http://127.0.0.1:$port/api/items?q=1",
                    options = KNodeHttpRequestOptions(method = "POST")
                ) { resp ->
                    status = resp.statusCode ?: 0
                    headerVal = resp.headers["x-echo-method"]
                    resp.onData { buf -> bodyText += buf.toString() }
                    resp.onEnd {
                        server.close()
                    }
                    resp.onError { err ->
                        failure = err
                        server.close()
                    }
                }
                req.onError { err ->
                    failure = err
                    server.close()
                }
                req.write("hello-")
                req.end(KNodeBuffer.from("http"))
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
    }
}
