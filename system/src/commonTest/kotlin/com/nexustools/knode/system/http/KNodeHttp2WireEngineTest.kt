package com.nexustools.knode.system.http

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KNodeHttp2WireEngineTest {
    @Test
    fun hpackHuffmanMatchesRfc7541TestVectors() {
        val authorityHuff = KNodeHttp2HpackCodec.encodeHuffman("www.example.com".encodeToByteArray())
        assertEquals("f1e3c2e5f23a6ba0ab90f4ff", authorityHuff.toHex())
        assertEquals("www.example.com", KNodeHttp2HpackCodec.decodeHuffman(authorityHuff, 0, authorityHuff.size).decodeToString())

        val dateHuff = KNodeHttp2HpackCodec.encodeHuffman("Mon, 21 Oct 2013 20:13:21 GMT".encodeToByteArray())
        assertEquals("d07abe941054d444a8200595040b8166e082a62d1bff", dateHuff.toHex())
        assertEquals(
            "Mon, 21 Oct 2013 20:13:21 GMT",
            KNodeHttp2HpackCodec.decodeHuffman(dateHuff, 0, dateHuff.size).decodeToString()
        )
    }

    @Test
    fun headersContinuationAndDataFramesRoundTripAcrossEngines() {
        val client = KNodeHttp2WireEngine(
            initialRemoteSettings = KNodeHttp2Settings(maxFrameSize = 16384)
        )
        val server = KNodeHttp2WireEngine(
            initialLocalSettings = KNodeHttp2Settings(maxFrameSize = 16384)
        )

        val headers = listOf(
            KNodeHttp2Header(":method", "POST"),
            KNodeHttp2Header(":scheme", "https"),
            KNodeHttp2Header(":authority", "api.example.com"),
            KNodeHttp2Header(":path", "/v1/items"),
            KNodeHttp2Header("x-custom-token", "secret", sensitive = true)
        )
        val wireBytes = client.encodeSettings(KNodeHttp2Settings()) +
            client.encodeHeaders(streamId = 1, headers = headers, endStream = false) +
            client.encodeData(streamId = 1, data = "hello-h2".encodeToByteArray(), endStream = true)

        val events = server.feedEvents(wireBytes)
        assertTrue(events[0] is KNodeHttp2SettingsEvent)
        val hEvent = events[1] as KNodeHttp2HeadersEvent
        assertEquals(1, hEvent.streamId)
        assertEquals(headers.map { it.name to it.value }, hEvent.headers.map { it.name to it.value })
        val dEvent = events[2] as KNodeHttp2DataEvent
        assertEquals(1, dEvent.streamId)
        assertTrue(dEvent.endStream)
        assertContentEquals("hello-h2".encodeToByteArray(), dEvent.data)
    }

    private fun ByteArray.toHex(): String = joinToString("") { b ->
        val v = b.toInt() and 0xFF
        val hi = "0123456789abcdef"[v ushr 4]
        val lo = "0123456789abcdef"[v and 0x0F]
        "$hi$lo"
    }
}
