package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("KNodeHttp1WireCodec")
val knodeHttp1WireCodecSuite = jestSuite("KNodeHttp1WireCodec") {
    describe("KNodeHttp1WireCodec") {
        it("incrementalChunkedRequestWithTrailersParsesAcrossSingleByteChunks") {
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
            expect(headEvent.head.method).toBe("POST")
            expect(headEvent.head.target).toBe("/upload")
            expect(headEvent.head.httpVersion).toBe("1.1")
            expect(headEvent.head.isChunked).toBe(true)

            val body = allEvents.filterIsInstance<KNodeHttp1BodyChunkEvent>()
                .joinToString("") { it.data.decodeToString() }
            expect(body).toBe("Hello World!")

            val trailers = allEvents.filterIsInstance<KNodeHttp1TrailersEvent>().single()
            expect(trailers.trailers.single().name).toBe("X-Checksum")
            expect(trailers.trailers.single().value).toBe("42")
            expect(allEvents.filterIsInstance<KNodeHttp1MessageCompleteEvent>().size).toBe(1)
        }

        it("serializeAndParseResponseRoundTrip") {
            val rawHead = KNodeHttp1WireCodec.serializeResponse(
                statusCode = 200,
                statusMessage = "OK",
                headers = listOf(KNodeHttp1Header("Content-Length", "4"))
            )
            val packet = rawHead + "pong".encodeToByteArray()

            val codec = KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE)
            val events = codec.feed(packet)
            val resHead = events.filterIsInstance<KNodeHttp1ResponseHeadEvent>().single().head
            expect(resHead.statusCode).toBe(200)
            expect(resHead.statusMessage).toBe("OK")
            expect(resHead.contentLength).toBe(4L)
            val body = events.filterIsInstance<KNodeHttp1BodyChunkEvent>().single().data.decodeToString()
            expect(body).toBe("pong")
            expect(events.last() is KNodeHttp1MessageCompleteEvent).toBe(true)
        }

        it("serializeRejectsHeaderInjection") {
            expect {
                KNodeHttp1WireCodec.serializeRequest(
                    method = "GET",
                    target = "/",
                    headers = listOf(KNodeHttp1Header("X-Test", "bad\r\nInjected: 1"))
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec.serializeRequest(method = "GET BAD", target = "/", headers = emptyList())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec.serializeResponse(statusCode = 99, statusMessage = "Bad", headers = emptyList())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec.serializeChunk(byteArrayOf(1, 2), offset = -1)
            }.toThrow(KNodeException::class)
        }

        it("pipeliningEofBodiesInformationalResponsesAndErrorsAreHandled") {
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
            expect(reqEvents.filterIsInstance<KNodeHttp1RequestHeadEvent>().size).toBe(2)
            expect(reqEvents.filterIsInstance<KNodeHttp1BodyChunkEvent>().single().data.decodeToString()).toBe("ab")
            expect(reqEvents.filterIsInstance<KNodeHttp1TrailersEvent>().single().trailers.single().name).toBe("X-End")
            expect(reqEvents.filterIsInstance<KNodeHttp1MessageCompleteEvent>().size).toBe(2)
            expect(reqCodec.finishOnEof().isEmpty()).toBe(true)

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
            expect(heads).toEqual(listOf(100, 204, 200))
            expect(
                (ev1 + ev2).filterIsInstance<KNodeHttp1BodyChunkEvent>().joinToString("") { it.data.decodeToString() }
            ).toBe("stream-until-eof")
            expect((ev1 + ev2).filterIsInstance<KNodeHttp1MessageCompleteEvent>().size).toBe(2)

            // Reset + error paths
            reqCodec.reset()
            expect { reqCodec.feed(byteArrayOf(1), offset = 1, length = 1) }.toThrow(KNodeException::class)
            expect {
                val tiny = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST, maxHeaderBytes = 8)
                tiny.feed("GET / HTTP/1.1\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("BAD_REQUEST_LINE\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("GET / HTTP/1.1\r\nBad Header: 1\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                    "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\nContent-Length: 5\r\n\r\n".encodeToByteArray()
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                    "POST / HTTP/1.1\r\nContent-Length: 1\r\nContent-Length: 2\r\n\r\n".encodeToByteArray()
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                    "POST / HTTP/1.1\r\nContent-Length: -1\r\n\r\n".encodeToByteArray()
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE).feed("NOTHTTP 200 OK\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE).feed("HTTP/1.1 99 Bad\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                val partial = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST)
                partial.feed("POST / HTTP/1.1\r\nContent-Length: 10\r\n\r\nhi".encodeToByteArray())
                partial.finishOnEof()
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                    "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nZZ\r\n".encodeToByteArray()
                )
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed(
                    "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n1\r\naXY".encodeToByteArray()
                )
            }.toThrow(KNodeException::class)

            // Additional HTTP/1.1 edge cases: 304/HEAD bodyless, Content-Length: 0, empty start line, bad status, trailers, compaction
            val headReqCodec = KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE)
            val res304 = headReqCodec.feed("HTTP/1.1 304 Not Modified\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".encodeToByteArray())
            expect(res304.filterIsInstance<KNodeHttp1MessageCompleteEvent>().size).toBe(2)

            val chunkLfCodec = KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST)
            val bigTarget = "/x".repeat(2500) // > 4096 bytes so compactBuffer slides partial buffer
            val chunkLfEvents = chunkLfCodec.feed(
                ("POST $bigTarget HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n1\na\n0\n\nPOST /after HTTP/1.1\r\n\r\n").encodeToByteArray()
            )
            expect(chunkLfEvents.filterIsInstance<KNodeHttp1MessageCompleteEvent>().size).toBe(2)

            // finishOnEof on empty BODY_UNTIL_EOF and on incomplete headers
            val eofEmpty = KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE)
            eofEmpty.feed("HTTP/1.1 200 OK\r\n\r\n".encodeToByteArray())
            expect(eofEmpty.finishOnEof().single() is KNodeHttp1MessageCompleteEvent).toBe(true)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).apply {
                    feed("GET / HTTP/1.1\r\n".encodeToByteArray())
                    finishOnEof()
                }
            }.toThrow(KNodeException::class)

            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST, maxHeaderBytes = 8)
                    .feed("GET /long HTTP/1.1\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("GET / HTTP/1.1\r\nNoColon\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("POST / HTTP/1.1\r\nContent-Length: abc\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.RESPONSE).feed("HTTP/1.1 XYZ OK\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\nfffffffff\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n1\r\na\rX".encodeToByteArray())
            }.toThrow(KNodeException::class)
            expect {
                KNodeHttp1WireCodec(KNodeHttp1Mode.REQUEST).feed("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n0\r\nBadTrailer\r\n\r\n".encodeToByteArray())
            }.toThrow(KNodeException::class)
        }
    }
}
