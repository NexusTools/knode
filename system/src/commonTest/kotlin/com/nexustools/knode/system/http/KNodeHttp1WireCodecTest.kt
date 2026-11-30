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
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec.serializeRequest(method = "GET BAD", target = "/", headers = emptyList())
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec.serializeResponse(statusCode = 99, statusMessage = "Bad", headers = emptyList())
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec.serializeChunk(byteArrayOf(1, 2), offset = -1)
        }
    }

    @Test
    fun pipeliningEofBodiesInformationalResponsesAndErrorsAreHandled() {
        val reqWire = KNodeHttp1WireCodec.serializeRequest(
            method = "PUT",
            target = "/items",
            headers = listOf(KNodeHttp1Header("Transfer-Encoding", "chunked"))
        ) + KNodeHttp1WireCodec.serializeChunk("ab".encodeToByteArray(), offset = 0, length = 2) +
            KNodeHttp1WireCodec.serializeChunk(ByteArray(0)) +
            KNodeHttp1WireCodec.serializeRequest(
                method = "POST",
                target = "/trail",
                headers = listOf(KNodeHttp1Header("Transfer-Encoding", "chunked"))
            ) + KNodeHttp1WireCodec.serializeFinalChunk(listOf(KNodeHttp1Header("X-End", "ok")))

        val reqCodec = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST)
        val reqEvents = reqCodec.feed(reqWire)
        assertEquals(2, reqEvents.filterIsInstance<KNodeHttp1RequestHeadEvent>().size)
        assertEquals("ab", reqEvents.filterIsInstance<KNodeHttp1BodyChunkEvent>().single().data.decodeToString())
        assertEquals("X-End", reqEvents.filterIsInstance<KNodeHttp1TrailersEvent>().single().trailers.single().name)
        assertEquals(2, reqEvents.filterIsInstance<KNodeHttp1MessageCompleteEvent>().size)
        assertTrue(reqCodec.finishOnEof().isEmpty())

        // Response with 100 Continue + 204 No Content + close-delimited body
        val resCodec = KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE)
        val multi = (
            "HTTP/1.1 100 Continue\n\n" +
                "HTTP/1.1 204 No Content\r\n\r\n" +
                "HTTP/1.1 200\r\nConnection: close\r\n\r\nstream-until-eof"
            ).encodeToByteArray()
        val ev1 = resCodec.feed(multi)
        val ev2 = resCodec.finishOnEof()
        val heads = ev1.filterIsInstance<KNodeHttp1ResponseHeadEvent>().map { it.head.statusCode }
        assertEquals(listOf(100, 204, 200), heads)
        assertEquals(
            "stream-until-eof",
            (ev1 + ev2).filterIsInstance<KNodeHttp1BodyChunkEvent>().joinToString("") { it.data.decodeToString() }
        )
        assertEquals(2, (ev1 + ev2).filterIsInstance<KNodeHttp1MessageCompleteEvent>().size)

        // Reset + error paths
        reqCodec.reset()
        assertFailsWith<KNodeException> { reqCodec.feed(byteArrayOf(1), offset = 1, length = 1) }
        assertFailsWith<KNodeException> {
            val tiny = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST, maxHeaderBytes = 8)
            tiny.feed("GET / HTTP/1.1\r\n\r\n".encodeToByteArray())
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("BAD_REQUEST_LINE\r\n\r\n".encodeToByteArray())
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("GET / HTTP/1.1\r\nBad Header: 1\r\n\r\n".encodeToByteArray())
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\nContent-Length: 5\r\n\r\n".encodeToByteArray()
            )
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                "POST / HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n".encodeToByteArray()
            )
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                "POST / HTTP/1.1\r\nContent-Length: -1\r\n\r\n".encodeToByteArray()
            )
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE).feed("NOTHTTP 200 OK\r\n\r\n".encodeToByteArray())
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE).feed("HTTP/1.1 99 Bad\r\n\r\n".encodeToByteArray())
        }
        assertFailsWith<KNodeException> {
            val partial = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST)
            partial.feed("POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nhi".encodeToByteArray())
            partial.finishOnEof()
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nZZ\r\n".encodeToByteArray()
            )
        }
        assertFailsWith<KNodeException> {
            KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n1\r\naXY".encodeToByteArray()
            )
        }
    }
}
