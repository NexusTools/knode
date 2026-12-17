package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

private fun ByteArray.toHex(): String = joinToString("") { b ->
    val v = b.toInt() and 0xFF
    val hi = "0123456789abcdef"[v ushr 4]
    val lo = "0123456789abcdef"[v and 0x0F]
    "$hi$lo"
}

@JestSuite("KNodeHttp2WireEngine")
val knodeHttp2WireEngineSuite = jestSuite("KNodeHttp2WireEngine") {
    describe("KNodeHttp2WireEngine") {
        it("hpackHuffmanMatchesRfc7541TestVectors") {
            val authorityHuff = KNodeHttp2HpackCodec.encodeHuffman("www.example.com".encodeToByteArray())
            expect(authorityHuff.toHex()).toBe("f1e3c2e5f23a6ba0ab90f4ff")
            expect(KNodeHttp2HpackCodec.decodeHuffman(authorityHuff, 0, authorityHuff.size).decodeToString())
                .toBe("www.example.com")

            val dateHuff = KNodeHttp2HpackCodec.encodeHuffman("Mon, 21 Oct 2013 20:13:21 GMT".encodeToByteArray())
            expect(dateHuff.toHex()).toBe("d07abe941054d444a8200595040b8166e082a62d1bff")
            expect(KNodeHttp2HpackCodec.decodeHuffman(dateHuff, 0, dateHuff.size).decodeToString())
                .toBe("Mon, 21 Oct 2013 20:13:21 GMT")
        }

        it("headersContinuationAndDataFramesRoundTripAcrossEngines") {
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
            expect(events[0] is KNodeHttp2SettingsEvent).toBe(true)
            val hEvent = events[1] as KNodeHttp2HeadersEvent
            expect(hEvent.streamId).toBe(1)
            expect(hEvent.headers.map { it.name to it.value }).toEqual(headers.map { it.name to it.value })
            val dEvent = events[2] as KNodeHttp2DataEvent
            expect(dEvent.streamId).toBe(1)
            expect(dEvent.endStream).toBe(true)
            expect(dEvent.data).toEqual("hello-h2".encodeToByteArray())
        }

        it("allFrameTypesContinuationSplittingAndProtocolErrorsAreCovered") {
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
            expect(sEvents.size).toBe(2)
            val s0 = sEvents[0] as KNodeHttp2SettingsEvent
            expect(s0.ack).toBe(false)
            expect(s0.parameters[KNodeHttp2Settings.ID_HEADER_TABLE_SIZE]).toBe(2048L)
            expect((sEvents[1] as KNodeHttp2SettingsEvent).ack).toBe(true)
            expect(server.remoteSettings.maxConcurrentStreams).toBe(100L)

            // Large header block (>16KB) triggers CONTINUATION splitting + large DATA splitting
            val manyHeaders = (1..260).map { idx ->
                KNodeHttp2Header("x-hdr-$idx", "value-".repeat(12) + idx)
            }
            val bigHeadersWire = client.encodeHeaders(streamId = 3, headers = manyHeaders, endStream = false, useHuffman = false)
            val headerFrames = server.feedFrames(bigHeadersWire)
            expect(headerFrames.size).toBeGreaterThanOrEqual(2)
            expect(headerFrames[0].type).toBe(KNodeHttp2FrameType.HEADERS)
            expect(headerFrames[1].type).toBe(KNodeHttp2FrameType.CONTINUATION)
            var assembled: KNodeHttp2Event? = null
            for (f in headerFrames) {
                assembled = server.processFrame(f)
            }
            val hEv = assembled as KNodeHttp2HeadersEvent
            expect(hEv.streamId).toBe(3)
            expect(hEv.headers.size).toBe(260)

            val bigDataWire = client.encodeData(streamId = 3, data = ByteArray(20000) { 0x5A }, endStream = true)
            val dataEvents = server.feedEvents(bigDataWire).filterIsInstance<KNodeHttp2DataEvent>()
            expect(dataEvents.size).toBe(2)
            expect(dataEvents[0].data.size).toBe(16384)
            expect(dataEvents[0].endStream).toBe(false)
            expect(dataEvents[1].data.size).toBe(3616)
            expect(dataEvents[1].endStream).toBe(true)

            // Empty data frame with END_STREAM
            val emptyDataEv = server.feedEvents(client.encodeData(streamId = 5, data = ByteArray(0), endStream = true)).single() as KNodeHttp2DataEvent
            expect(emptyDataEv.data.size).toBe(0)
            expect(emptyDataEv.endStream).toBe(true)

            // PING, WINDOW_UPDATE, RST_STREAM, GOAWAY, PRIORITY, PUSH_PROMISE, UNKNOWN
            val pingOpaque = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val pingEv = server.feedEvents(client.encodePing(pingOpaque, ack = true)).single() as KNodeHttp2PingEvent
            expect(pingEv.ack).toBe(true)
            expect(pingEv.opaqueData).toEqual(pingOpaque)

            val wuEv = server.feedEvents(client.encodeWindowUpdate(streamId = 0, increment = 4096)).single() as KNodeHttp2WindowUpdateEvent
            expect(wuEv.streamId).toBe(0)
            expect(wuEv.windowSizeIncrement).toBe(4096)

            val rstEv = server.feedEvents(client.encodeRstStream(streamId = 3, errorCode = KNodeHttp2ErrorCode.CANCEL.code)).single() as KNodeHttp2RstStreamEvent
            expect(rstEv.streamId).toBe(3)
            expect(rstEv.errorCode).toBe(KNodeHttp2ErrorCode.CANCEL.code)
            expect(KNodeHttp2ErrorCode.fromCode(rstEv.errorCode)).toBe(KNodeHttp2ErrorCode.CANCEL)
            expect(KNodeHttp2ErrorCode.fromCode(9999L)).toBe(KNodeHttp2ErrorCode.INTERNAL_ERROR)

            val goAwayEv = server.feedEvents(client.encodeGoAway(lastStreamId = 3, errorCode = KNodeHttp2ErrorCode.NO_ERROR.code, debugData = "bye".encodeToByteArray())).single() as KNodeHttp2GoAwayEvent
            expect(goAwayEv.lastStreamId).toBe(3)
            expect(goAwayEv.debugData.decodeToString()).toBe("bye")

            // Padded DATA, HEADERS with PADDED+PRIORITY, PRIORITY frame, PUSH_PROMISE + CONTINUATION, UNKNOWN frame
            val paddedData = KNodeHttp2WireEngine.encodeFrame(
                KNodeHttp2FrameType.DATA.code,
                KNodeHttp2FrameFlags.PADDED or KNodeHttp2FrameFlags.END_STREAM,
                streamId = 7,
                payload = byteArrayOf(2, 'h'.code.toByte(), 'i'.code.toByte(), 0, 0)
            )
            expect((server.feedEvents(paddedData).single() as KNodeHttp2DataEvent).data.decodeToString()).toBe("hi")

            val prioPayload = byteArrayOf(0x80.toByte(), 0, 0, 1, 31) // exclusive=true, dep=1, weight=32
            val prioEv = server.feedEvents(
                KNodeHttp2WireEngine.encodeFrame(KNodeHttp2FrameType.PRIORITY.code, 0, 9, prioPayload)
            ).single() as KNodeHttp2PriorityEvent
            expect(prioEv.exclusive).toBe(true)
            expect(prioEv.streamDependency).toBe(1)
            expect(prioEv.weight).toBe(32)

            val hpackBlock = client.hpackEncoder.encode(listOf(KNodeHttp2Header(":path", "/push")))
            val paddedPrioHeaders = KNodeHttp2WireEngine.encodeFrame(
                KNodeHttp2FrameType.HEADERS.code,
                KNodeHttp2FrameFlags.PADDED or KNodeHttp2FrameFlags.PRIORITY or KNodeHttp2FrameFlags.END_HEADERS,
                streamId = 9,
                payload = byteArrayOf(1) + prioPayload + hpackBlock + byteArrayOf(0)
            )
            val ppHEv = server.feedEvents(paddedPrioHeaders).single() as KNodeHttp2HeadersEvent
            expect(ppHEv.exclusive).toBe(true)
            expect(ppHEv.streamDependency).toBe(1)
            expect(ppHEv.weight).toBe(32)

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
            expect(pushEv.streamId).toBe(9)
            expect(pushEv.promisedStreamId).toBe(10)

            expect(server.processFrame(KNodeHttp2Frame(0xFE, 0, 0, ByteArray(0)))).toBeNull()
            expect(KNodeHttp2FrameType.fromCode(0xFE)).toBe(KNodeHttp2FrameType.UNKNOWN)
            server.reset()

            // Protocol error branches
            expect { client.encodePing(byteArrayOf(1, 2, 3)) }.toThrow(KNodeException::class)
            expect { client.encodeWindowUpdate(0, 0) }.toThrow(KNodeException::class)
            expect { client.encodeRstStream(0, 0L) }.toThrow(KNodeException::class)
            expect { server.feedFrames(byteArrayOf(0), offset = -1) }.toThrow(KNodeException::class)
            expect {
                server.feedFrames(KNodeHttp2WireEngine.encodeFrame(KNodeHttp2FrameType.DATA.code, 0, 1, ByteArray(20000)))
            }.toThrow(KNodeException::class)
            expect {
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.CONTINUATION.code, 0, 1, ByteArray(0)))
            }.toThrow(KNodeException::class)
            expect {
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 1, ByteArray(0)))
            }.toThrow(KNodeException::class)
            expect {
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, KNodeHttp2FrameFlags.ACK, 0, byteArrayOf(1)))
            }.toThrow(KNodeException::class)
            expect {
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(1, 2, 3)))
            }.toThrow(KNodeException::class)
            expect {
                // SETTINGS_ENABLE_PUSH = 2 (invalid)
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(0, 2, 0, 0, 0, 2)))
            }.toThrow(KNodeException::class)
            expect {
                // SETTINGS_MAX_FRAME_SIZE = 100 (< 16384)
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(0, 5, 0, 0, 0, 100)))
            }.toThrow(KNodeException::class)
            expect {
                // WINDOW_UPDATE increment = 0
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.WINDOW_UPDATE.code, 0, 0, byteArrayOf(0, 0, 0, 0)))
            }.toThrow(KNodeException::class)
            expect {
                // GOAWAY too short
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.GOAWAY.code, 0, 0, byteArrayOf(0, 1, 2)))
            }.toThrow(KNodeException::class)
            expect {
                // DATA bad padding
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.DATA.code, KNodeHttp2FrameFlags.PADDED, 1, byteArrayOf(5, 1)))
            }.toThrow(KNodeException::class)
            expect {
                // Missing CONTINUATION after partial HEADERS
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.HEADERS.code, 0, 11, byteArrayOf(0x82.toByte())))
                server.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PING.code, 0, 0, ByteArray(8)))
            }.toThrow(KNodeException::class)
        }

        it("hpackDynamicTableEvictionSizeUpdatesAndErrorPathsWork") {
            val enc = KNodeHttp2HpackCodec(initialMaxTableSize = 128)
            val dec = KNodeHttp2HpackCodec(initialMaxTableSize = 128)

            val h1 = listOf(KNodeHttp2Header("x-a", "1111111111")) // 3+10+32 = 45 bytes
            val h2 = listOf(KNodeHttp2Header("x-b", "2222222222")) // 45 bytes -> 90 total
            val h3 = listOf(KNodeHttp2Header("x-c", "3333333333")) // 45 bytes -> evicts h1

            expect(dec.decode(enc.encode(h1))).toEqual(h1)
            expect(enc.dynamicTableCount()).toBe(1)
            expect(enc.currentTableByteSize()).toBe(45)
            expect(dec.decode(enc.encode(h2))).toEqual(h2)
            // Reuse dynamic table exact match and name match
            expect(dec.decode(enc.encode(h1))).toEqual(h1)
            expect(dec.decode(enc.encode(listOf(KNodeHttp2Header("x-a", "other")))))
                .toEqual(listOf(KNodeHttp2Header("x-a", "other")))
            // Trigger eviction
            expect(dec.decode(enc.encode(h3))).toEqual(h3)
            expect(enc.currentTableByteSize()).toBeLessThanOrEqual(128)

            // Update allowed table size down -> emits size update prefix
            enc.updateAllowedTableSize(64)
            dec.updateAllowedTableSize(64)
            expect(enc.maxTableSize()).toBe(64)
            expect(dec.decode(enc.encode(h3))).toEqual(h3)

            // Oversized entry clears dynamic table
            val huge = listOf(KNodeHttp2Header("x-huge", "v".repeat(80)))
            expect(dec.decode(enc.encode(huge))).toEqual(huge)
            expect(enc.dynamicTableCount()).toBe(0)

            // Literal without indexing (0x00) + sensitive (0x10)
            val neverIdx = byteArrayOf(0x00, 0x03, 'f'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 0x03, 'b'.code.toByte(), 'a'.code.toByte(), 'r'.code.toByte())
            expect(dec.decode(neverIdx)).toEqual(listOf(KNodeHttp2Header("foo", "bar")))

            // Error paths
            expect { dec.decode(byteArrayOf(0x80.toByte())) }.toThrow(KNodeException::class) // index 0
            expect { dec.decode(byteArrayOf(0xFF.toByte(), 0x01)) }.toThrow(KNodeException::class) // OOB index
            expect { dec.decode(byteArrayOf(0x82.toByte(), 0x20)) }.toThrow(KNodeException::class) // size update after header
            expect { dec.decode(byteArrayOf(0x3F, 0x7F)) }.toThrow(KNodeException::class) // size update > maxAllowedTableSize
            expect { dec.decode(byteArrayOf(0x40)) }.toThrow(KNodeException::class) // truncated string
            expect { dec.decode(byteArrayOf(0x40, 0x01, 'a'.code.toByte()), offset = -1) }.toThrow(KNodeException::class)
            expect { KNodeHttp2HpackCodec.decodeHuffman(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()), 0, 4) }.toThrow(KNodeException::class) // EOS / invalid
            expect { KNodeHttp2HpackCodec.decodeHuffman(byteArrayOf(0x00), 0, 1) }.toThrow(KNodeException::class) // invalid non-1 padding

            // HPACK size increase, static-name sensitive header, multi-byte integer (> 127), and ByteSink growth
            val defaultCodec = KNodeHttp2HpackCodec()
            defaultCodec.updateAllowedTableSize(8192)
            expect(defaultCodec.maxTableSize()).toBe(8192)
            val longSensitive = listOf(KNodeHttp2Header("authorization", "tok-".repeat(40), sensitive = true))
            val encodedSens = defaultCodec.encode(longSensitive, useHuffman = false)
            expect(defaultCodec.decode(encodedSens)).toEqual(longSensitive)

            // Multi-byte integer overflow & truncation
            expect { defaultCodec.decode(byteArrayOf(0xFF.toByte())) }.toThrow(KNodeException::class)
            expect { defaultCodec.decode(byteArrayOf(0xFF.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x01)) }
                .toThrow(KNodeException::class)

            // Extra HTTP/2 engine framing & error branches
            val engine2 = KNodeHttp2WireEngine()
            // Partial frame wait (incomplete 9-byte header) + compactRx > 4096 bytes
            expect(engine2.feedFrames(byteArrayOf(0, 0, 4)).isEmpty()).toBe(true)
            engine2.reset()
            val bigFrame = KNodeHttp2WireEngine.encodeFrame(KNodeHttp2FrameType.DATA.code, KNodeHttp2FrameFlags.END_STREAM, 1, ByteArray(4100))
            val splitFrames = engine2.feedFrames(bigFrame + byteArrayOf(0, 0, 1))
            expect(splitFrames.size).toBe(1)
            engine2.reset()

            // GoAway without debug data, headers event default args, PushPromise single frame
            val gaNoDebug = engine2.feedEvents(engine2.encodeGoAway(1, 0L)).single() as KNodeHttp2GoAwayEvent
            expect(gaNoDebug.debugData.size).toBe(0)
            val hEvDef = KNodeHttp2HeadersEvent(streamId = 1, headers = emptyList(), endStream = false)
            expect(hEvDef.weight).toBe(16)
            val singlePush = KNodeHttp2WireEngine.encodeFrame(
                KNodeHttp2FrameType.PUSH_PROMISE.code,
                KNodeHttp2FrameFlags.END_HEADERS,
                streamId = 3,
                payload = byteArrayOf(0, 0, 0, 4) + engine2.hpackEncoder.encode(listOf(KNodeHttp2Header(":method", "GET")))
            )
            expect((engine2.feedEvents(singlePush).single() as KNodeHttp2PushPromiseEvent).promisedStreamId).toBe(4)

            expect { engine2.encodeData(1, ByteArray(4), offset = -1) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.HEADERS.code, KNodeHttp2FrameFlags.PADDED, 1, byteArrayOf(10, 0))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.HEADERS.code, KNodeHttp2FrameFlags.PRIORITY, 1, byteArrayOf(1, 2))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PUSH_PROMISE.code, KNodeHttp2FrameFlags.PADDED, 1, ByteArray(0))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PUSH_PROMISE.code, 0, 1, byteArrayOf(1, 2))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PRIORITY.code, 0, 1, byteArrayOf(1, 2))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.RST_STREAM.code, 0, 1, byteArrayOf(1, 2))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.SETTINGS.code, 0, 0, byteArrayOf(0, 4, 0x80.toByte(), 0, 0, 0))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PING.code, 0, 1, ByteArray(8))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.PING.code, 0, 0, ByteArray(4))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.GOAWAY.code, 0, 1, ByteArray(8))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.WINDOW_UPDATE.code, 0, 0, ByteArray(2))) }.toThrow(KNodeException::class)
            expect { engine2.processFrame(KNodeHttp2Frame(KNodeHttp2FrameType.DATA.code, KNodeHttp2FrameFlags.PADDED, 1, ByteArray(0))) }.toThrow(KNodeException::class)
        }
    }
}
