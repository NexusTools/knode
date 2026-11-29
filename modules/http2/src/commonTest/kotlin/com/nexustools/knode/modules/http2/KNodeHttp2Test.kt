package com.nexustools.knode.modules.http2

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeHttp2Test {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun h2cServerMultiplexesConcurrentStreamsAndPingWorks() {
        KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
        assertSame(KNodeHttp2, KNode.http2)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.HTTP2))

        if (!KNodeHttp2.isNativeBackend()) {
            return
        }

        val server = KNodeHttp2.createServer { stream, headers ->
            val path = headers[KNodeHttp2Constants.HTTP2_HEADER_PATH] ?: "/"
            val chunks = mutableListOf<String>()
            stream.onData { buf -> chunks.add(buf.toString()) }
            stream.onEnd {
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

        val loop = KNodeEventLoop.current()
        var status1 = ""
        var status2 = ""
        var body1 = ""
        var body2 = ""
        var pingRtt = -1L
        var remaining = 3
        var failure: Throwable? = null

        loop.withCurrent {
            server.listen(0, "127.0.0.1") {
                val port = server.address()!!.port
                val client = KNodeHttp2.connect("http://127.0.0.1:$port") { sess ->
                    fun checkDone() {
                        remaining--
                        if (remaining == 0) {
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
        assertTrue(pingRtt >= 0L)
    }
}
