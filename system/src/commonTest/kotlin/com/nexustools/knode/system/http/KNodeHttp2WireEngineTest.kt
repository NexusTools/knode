package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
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

    @Test
    fun allFrameTypesContinuationSplittingAndProtocolErrorsAreCovered() {
        val client = KNodeHttp2WireEngine()
        val server = KNodeHttp2WireEngine()

        val fullSettings = KNodeHttp2Settings(
            headerTableSize = 2048,
            enablePush = false,
            maxConcurrentStreams = 100L,
            initialWindowSize = 32768,
            maxFrameSize = 16384,
            maxHeaderListSize = 8192L
        )
        val settingsWire = client.encodeSettings(fullSettings) + client.encodeSettingsAck()
        val sEvents = server.feedEvents(settingsWire)
        assertEquals(2, sEvents.size)
        val s0 = sEvents[0] as KNodeHttp2SettingsEvent
        assertEquals(false, s0.ack)
        assertEquals(2048L, s0.parameters[KNodeHttp2Settings.ID_HEADER_TABLE_SIZE])
        assertTrue((sEvents[1] as KNodeHttp2SettingsEvent).ack)
        assertEquals(100L, server.remoteSettings.maxConcurrentStreams)

        // Large header block (>16KB) triggers CONTINUATION splitting + large DATA splitting
        val manyHeaders = (1..260).map { idx ->
            KNodeHttp2Header("x-hdr-$idx", "value-".repeat(12) + idx)
        }
        val bigHeadersWire = client.encodeHeaders(streamId = 3, headers = manyHeaders, endStream = false, useHuffman = false)
        val headerFrames = server.feedFrames(bigHeadersWire)
        assertTrue(headerFrames.size >= 2)
        assertEquals(KNodeHttp2FrameType.HEADERS, headerFrames[0].type)
        assertEquals(KNodeHttp2FrameType.CONTINUATION, headerFrames[1].type)
        var assembled: KNodeHttp2Event? = null
        for (f in headerFrames) {
            assembled = server.processFrame(f)
        }
        val hEv = assembled as KNodeHttp2HeadersEvent
        assertEquals(3, hEv.streamId)
        assertEquals(260, hEv.headers.size)

        val bigDataWire = client.encodeData(streamId = 3, data = ByteArray(20000) { 0x5A }, endStream = true)
        val dataEvents = server.feedEvents(bigDataWire).filterIsInstance<KNodeHttp2DataEvent>()
        assertEquals(2, dataEvents.size)
        assertEquals(16384, dataEvents[0].data.size)
        assertEquals(false, dataEvents[0].endStream)
        assertEquals(3616, dataEvents[1].data.size)
        assertEquals(true, dataEvents[1].endStream)

        // Empty data frame with END_STREAM
        val emptyDataEv = server.feedEvents(client.encodeData(streamId = 5, data = ByteArray(0), endStream = true)).single() as KNodeHttp2DataEvent
        assertEquals(0, emptyDataEv.data.size)
        assertTrue(emptyDataEv.endStream)

        // PING, WINDOW_UPDATE, RST_STREAM, GOAWAY, PRIORITY, PUSH_PROMISE, UNKNOWN
        val pingOpaque = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val pingEv = server.feedEvents(client.encodePing(pingOpaque, ack = true)).single() as KNodeHttp2PingEvent
        assertTrue(pingEv.ack)
        assertContentEquals(pingOpaque, pingEv.opaqueData)

        val wuEv = server.feedEvents(client.encodeWindowUpdate(streamId = 0, increment = 4096)).single() as KNodeHttp2WindowUpdateEvent
        assertEquals(0, wuEv.streamId)
        assertEquals(4096, wuEv.windowSizeIncrement)

        val rstEv = server.feedEvents(client.encodeRstStream(streamId = 3, errorCode = KNodeHttp2ErrorCode.CANCEL.code)).single() as KNodeHttp2RstStreamEvent
        assertEquals(3, rstEv.streamId)
        assertEquals(KNodeHttp2ErrorCode.CANCEL.code, rstEv.errorCode)
        assertEquals(KNodeHttp2ErrorCode.CANCEL, KNodeHttp2ErrorCode.fromCode(rstEv.errorCode))
        assertEquals(KNodeHttp2ErrorCode.INTERNAL_ERROR, KNodeHttp2ErrorCode.fromCode(9999L))

        val goAwayEv = server.feedEvents(client.encodeGoAway(lastStreamId = 3, errorCode = KNodeHttp2ErrorCode.NO_ERROR.code, debugData = "bye".encodeToByteArray())).single() as KNodeHttp2GoAwayEvent
        assertEquals(3, goAwayEv.lastStreamId)
        assertEquals("bye", goAwayEv.debugData.decodeToString())

        // Padded DATA, HEADERS with PADDED+PRIORITY, PRIORITY frame, PUSH_PROMISE + CONTINUATION, UNKNOWN frame
        val paddedData = KNodeHttp2WireEngine.encodeFrame(
            KNodeHttp2FrameType.DATA.code,
            KNodeHttp2FrameFlags.PADDED or KNodeHttp2FrameFlags.END_STREAM,
            streamId = 7,
            payload = byteArrayOf(2, 'h'.code.toByte(), 'i'.code.toByte(), 0, 0)
        )
        assertEquals("hi", (server.feedEvents(paddedData).single() as KNodeHttp2DataEvent).data.decodeToString())

        val prioPayload = byteArrayOf(0x80.toByte(), 0, 0, 1, 31) // exclusive=true, dep=1, weight=32
        val prioEv = server.feedEvents(
            KNodeHttp2WireEngine.encodeFrame(KNodeHttp2FrameType.PRIORITY.code, 0, 9, prioPayload)
        ).single() as KNodeHttp2PriorityEvent
        assertTrue(prioEv.exclusive)
        assertEquals(1, prioEv.streamDependency)
        assertEquals(32, prioEv.weight)

        val hpackBlock = client.hpackEncoder.encode(listOf(KNodeHttp2Header(":path", "/push")))
        val paddedPrioHeaders = KNodeHttp2WireEngine.encodeFrame(
            KNodeHttp2FrameType.HEADERS.code,
            KNodeHttp2FrameFlags.PADDED or KNodeHttp2FrameFlags.PRIORITY or KNodeHttp2FrameFlags.END_HEADERS,
            streamId = 9,
            payload = byteArrayOf(1) + prioPayload + hpackBlock + byteArrayOf(0)
        )
        val ppHEv = server.feedEvents(paddedPrioHeaders).single() as KNodeHttp2HeadersEvent
        assertTrue(ppHEv.exclusive)
        assertEquals(1, ppHEv.streamDependency)
        assertEquals(32, ppHEv.weight)

        val pushBlock = client.hpackEncoder.encode(listOf(KNodeHttp2Header(":method", "GET")))
        val pushPromise = KNodeHttp2WireEngine.encodeFrame(
            KNodeHttp2FrameType.PUSH_PROMISE.code,
            KNodeHttp2FrameFlags.PADDED,
            streamId = 9,
            payload = byteArrayOf(1, 0, 0, 0, 10) + pushBlock.copyOfRange(0, 1) + byteArrayOf(0)
        ) + KNodeHttp2WireEngine.encodeFrame(
            KNodeHttp2FrameType.CONTINUATION.code,
            KNodeHttp2FrameFlags.END_HEADERS,
            streamId = 9,
            payload = pushBlock.copyOfRange(1, pushBlock.size)
        )
        val pushEv = server.feedEvents(pushPromise).single() as KNodeHttp2PushPromiseEvent
        assertEquals(9, pushEv.streamId)
        assertEquals(10, pushEv.promisedStreamId)

        assertNull(server.processFrame(KNodeHttp2Frame(0xFE, 0, 0, ByteArray(0))))
        assertEquals(KNodeHttp2FrameType.UNKNOWN, KNodeHttp2FrameType.fromCode(0xFE))
        server.reset()

        // Protocol error branches
        assertFailsWith<KNodeException> { client.encodePing(byteArrayOf(1, 2, 3)) }
        assertFailsWith<KNodeException> { client.encodeWindowUpdate(0, 0) }
        assertFailsWith<KNodeException> { client.encodeRstStream(0, 0L) }
        assertFailsWith<KNodeException> { server.feedFrames(byteArrayOf(0), offset = -1) }
        assertFailsWith<KNodeException> {
            server.feedFrames(KNodeHttp2WireEngine.encodeFrame(KNodeHttp2FrameType.DATA.code, 0, 1, ByteArray(20000)))
        }
        assertFailsWith<KNodeException> {
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.CONTINUATION.code, 0, 1, ByteArray(0)))
        }
        assertFailsWith<KNodeException> {
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 1, ByteArray(0)))
        }
        assertFailsWith<KNodeException> {
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, KNodeHttp2FrameFlags.ACK, 0, byteArrayOf(1)))
        }
        assertFailsWith<KNodeException> {
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(1, 2, 3)))
        }
        assertFailsWith<KNodeException> {
            // SETTINGS_ENABLE_PUSH = 2 (invalid)
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(0, 2, 0, 0, 0, 2)))
        }
        assertFailsWith<KNodeException> {
            // SETTINGS_MAX_FRAME_SIZE = 100 (< 16384)
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(0, 5, 0, 0, 0, 100)))
        }
        assertFailsWith<KNodeException> {
            // WINDOW_UPDATE increment = 0
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.WINDOW_UPDATE.code, 0, 0, byteArrayOf(0, 0, 0, 0)))
        }
        assertFailsWith<KNodeException> {
            // GOAWAY too short
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.GOAWAY.code, 0, 0, byteArrayOf(0, 1, 2)))
        }
        assertFailsWith<KNodeException> {
            // DATA bad padding
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.DATA.code, KNodeHttp2FrameFlags.PADDED, 1, byteArrayOf(5, 1)))
        }
        assertFailsWith<KNodeException> {
            // Missing CONTINUATION after partial HEADERS
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.HEADERS.code, 0, 11, byteArrayOf(0x82.toByte())))
            server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PING.code, 0, 0, ByteArray(8)))
        }
    }

    @Test
    fun hpackDynamicTableEvictionSizeUpdatesAndErrorPathsWork() {
        val enc = KNodeHttp2HpackCodec(initialMaxTableSize = 128)
        val dec = KNodeHttp2HpackCodec(initialMaxTableSize = 128)

        val h1 = listOf(KNodeHttp2Header("x-a", "1111111111")) // 3+10+32 = 45 bytes
        val h2 = listOf(KNodeHttp2Header("x-b", "2222222222")) // 45 bytes -> 90 total
        val h3 = listOf(KNodeHttp2Header("x-c", "3333333333")) // 45 bytes -> evicts h1

        assertEquals(h1, dec.decode(enc.encode(h1)))
        assertEquals(1, enc.dynamicTableCount())
        assertEquals(45, enc.currentTableByteSize())
        assertEquals(h2, dec.decode(enc.encode(h2)))
        // Reuse dynamic table exact match and name match
        assertEquals(h1, dec.decode(enc.encode(h1)))
        assertEquals(listOf(KNodeHttp2Header("x-a", "other")), dec.decode(enc.encode(listOf(KNodeHttp2Header("x-a", "other")))))
        // Trigger eviction
        assertEquals(h3, dec.decode(enc.encode(h3)))
        assertTrue(enc.currentTableByteSize() <= 128)

        // Update allowed table size down -> emits size update prefix
        enc.updateAllowedTableSize(64)
        dec.updateAllowedTableSize(64)
        assertEquals(64, enc.maxTableSize())
        assertEquals(h3, dec.decode(enc.encode(h3)))

        // Oversized entry clears dynamic table
        val huge = listOf(KNodeHttp2Header("x-huge", "v".repeat(80)))
        assertEquals(huge, dec.decode(enc.encode(huge)))
        assertEquals(0, enc.dynamicTableCount())

        // Literal without indexing (0x00) + sensitive (0x10)
        val neverIdx = byteArrayOf(0x00, 0x03, 'f'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 0x03, 'b'.code.toByte(), 'a'.code.toByte(), 'r'.code.toByte())
        assertEquals(listOf(KNodeHttp2Header("foo", "bar")), dec.decode(neverIdx))

        // Error paths
        assertFailsWith<KNodeException> { dec.decode(byteArrayOf(0x80.toByte())) } // index 0
        assertFailsWith<KNodeException> { dec.decode(byteArrayOf(0xFF.toByte(), 0x01)) } // OOB index
        assertFailsWith<KNodeException> { dec.decode(byteArrayOf(0x82.toByte(), 0x20)) } // size update after header
        assertFailsWith<KNodeException> { dec.decode(byteArrayOf(0x3F, 0x7F)) } // size update > maxAllowedTableSize
        assertFailsWith<KNodeException> { dec.decode(byteArrayOf(0x40)) } // truncated string
        assertFailsWith<KNodeException> { dec.decode(byteArrayOf(0x40, 0x01, 'a'.code.toByte()), offset = -1) }
        assertFailsWith<KNodeException> { KNodeHttp2HpackCodec.decodeHuffman(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()), 0, 4) } // EOS / invalid
        assertFailsWith<KNodeException> { KNodeHttp2HpackCodec.decodeHuffman(byteArrayOf(0x00), 0, 1) } // invalid non-1 padding
    }

    private fun ByteArray.toHex(): String = joinToString("") { b ->
        val v = b.toInt() and 0xFF
        val hi = "0123456789abcdef"[v ushr 4]
        val lo = "0123456789abcdef"[v and 0x0F]
        "$hi$lo"
    }
}
