@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import kotlin.js.ExperimentalWasmJsInterop

@JestSuite("WebZstd")
val webZstdSuite = jestSuite("WebZstd") {
    describe("WebZlibModule Zstd") {
        it("supportsSyncAsyncStreamingDictionariesAndErrorsInBrowser") {
            val zlib = WebZlibModule()
            val sample = KNodeBuffer.from("Web Zstd RFC 8878 payload 0123456789 ".repeat(30))
            val dict = KNodeBuffer.from("Web Zstd RFC 8878 payload ")
            val opts = KNodeZlibOptions(
                level = 4,
                dictionary = dict,
                params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )

            // Sync
            val comp = zlib.zstdCompressSync(sample, opts)
            expect(zlib.zstdDecompressSync(comp, opts).toString()).toBe(sample.toString())

            // Corrupt checksum & maxOutputLength
            val bad = comp.toByteArray().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte() }
            var errCode: String? = null
            try {
                zlib.zstdDecompressSync(KNodeBuffer.wrap(bad), opts)
            } catch (err: KNodeSystemException) {
                errCode = err.code
            }
            expect(errCode).toBe("ZSTD_error_checksum_wrong")
            expect {
                zlib.zstdDecompressSync(comp, KNodeZlibOptions(dictionary = dict, maxOutputLength = 10))
            }.toThrow(KNodeSystemException::class)

            // Async & Streaming
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var asyncOut: KNodeBuffer? = null
            var streamedOut: KNodeBuffer? = null
            var transformOut: KNodeBuffer? = null
            var asyncErr: Throwable? = null
            try {
                loop.withCurrent {
                    zlib.zstdCompress(sample, opts)
                        .thenCompose { c -> zlib.zstdDecompress(c, opts) }
                        .then { asyncOut = it }
                        .catchError { asyncErr = it }

                    val enc = zlib.createZstdCompress(opts)
                    val dec = zlib.createZstdDecompress(opts)
                    dec.readAll()
                        .then { streamedOut = it }
                        .catchError { asyncErr = it }
                    enc.pipe(dec)
                    enc.write(KNodeBuffer.from("web-part-1-"))
                    enc.flush().thenCompose {
                        enc.end(KNodeBuffer.from("web-part-2"))
                    }.catchError { asyncErr = it }

                    val xEnc = zlib.createZstdCompress()
                    val xDec = zlib.createZstdDecompress()
                    xEnc.transform(KNodeBuffer.from("web-xform")).thenCompose { c1 ->
                        xEnc.flushTransform().thenCompose { c2 ->
                            val list = listOfNotNull(c1, c2)
                            val buf = if (list.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(list)
                            xDec.transform(buf).thenCompose { d1 ->
                                xDec.flushTransform().then { d2 ->
                                    val dList = listOfNotNull(d1, d2)
                                    transformOut = if (dList.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(dList)
                                }
                            }
                        }
                    }.catchError { asyncErr = it }
                }
                loop.run()
                if (asyncErr != null) throw asyncErr!!
                expect(asyncOut?.toString()).toBe(sample.toString())
                expect(streamedOut?.toString()).toBe("web-part-1-web-part-2")
                expect(transformOut?.toString()).toBe("web-xform")
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
