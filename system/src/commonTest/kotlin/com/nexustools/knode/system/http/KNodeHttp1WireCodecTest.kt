package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KNodeHttp1WireCodecTest {
    @Test
    fun incrementalChunkedRequestWithTrailersParsesAcrossSingleByteChunks() {
        val wire = (
            "POST /upload HTTP/1.1\r\n" +
                "Host: example.com\r\n" +
                "Transfer-Encoding: chunked\r\n" +
                "\r\n" +
                "5;ext=1\r\nHello\r\n" +
                "7\r\n World!\r\n" +
                "0\r\n" +
                "X-Checksum: 42\r\n" +
                "\r\n"
            ).encodeToByteArray()

        val codec = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST)
        val allEvents = mutableListOf<KNodeHttp1ParseEvent>()
        for (b in wire) {
            allEvents.addAll(codec.feed(byteArrayOf(b)))
        }

        val headEvent = allEvents.filterIsInstance<KNodeHttp1RequestHeadEvent>().single()
        assertEquals("POST", headEvent.head.method)
        assertEquals("/upload", headEvent.head.target)
        assertEquals("1.1", headEvent.head.httpVersion)
        assertTrue(headEvent.head.isChunked)

        val body = allEvents.filterIsInstance<KNodeHttp1BodyChunkEvent>()
            .joinToString("") { it.data.decodeToString() }
        assertEquals("Hello World!", body)

        val trailers = allEvents.filterIsInstance<KNodeHttp1TrailersEvent>().single()
        assertEquals("X-Checksum", trailers.trailers.single().name)
        assertEquals("42", trailers.trailers.single().value)
        assertEquals(1, allEvents.filterIsInstance<KNodeHttp1MessageCompleteEvent>().size)
    }

    @Test
    fun serializeAndParseResponseRoundTrip() {
        val rawHead = KNodeHttp1WireCodec.serializeResponse(
            statusCode = 200,
            statusMessage = "OK",
            headers = listOf(KNodeHttp1Header("Content-Length", "4"))
        )
        val packet = rawHead + "pong".encodeToByteArray()

        val codec = KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE)
        val events = codec.feed(packet)
        val resHead = events.filterIsInstance<KNodeHttp1ResponseHeadEvent>().single().head
        assertEquals(200, resHead.statusCode)
        assertEquals("OK", resHead.statusMessage)
        assertEquals(4L, resHead.contentLength)
        val body = events.filterIsInstance<KNodeHttp1BodyChunkEvent>().single().data.decodeToString()
        assertEquals("pong", body)
        assertTrue(events.last() is KNodeHttp1MessageCompleteEvent)
    }

    @Test
    fun serializeRejectsHeaderInjection() {
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec.serializeRequest(
                method = "GET",
                target = "/",
                headers = listOf(KNodeHttp1Header("X-Test", "bad\r\nInjected: 1"))
            )
        }
    }
}
