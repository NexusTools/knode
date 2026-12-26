package com.nexustools.knode.modules.zlib

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions

@JestSuite("KNodeZlibZstd")
val knodeZlibZstdSuite = jestSuite("KNodeZlibZstd") {
    describe("KNodeZlib Zstd") {
        it("roundTripsSyncAsyncAndStreamingWithConstantsDictionariesAndErrors") {
            val sample = KNodeBuffer.from("Zstandard compression test payload 0123456789! ".repeat(40))
            val probe: KNodeBuffer
            try {
                probe = KNodeZlib.zstdCompressSync(sample)
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBeNotNull()
                return@it
            }
            expect(KNodeZlib.zstdDecompressSync(probe).toString()).toBe(sample.toString())

            // Constants sanity
            expect(KNodeZlib.constants.ZSTD_e_continue).toBe(0)
            expect(KNodeZlib.constants.ZSTD_e_flush).toBe(1)
            expect(KNodeZlib.constants.ZSTD_e_end).toBe(2)
            expect(KNodeZlib.constants.ZSTD_CLEVEL_DEFAULT).toBe(3)
            expect(KNodeZlib.constants.ZSTD_c_compressionLevel).toBe(100)
            expect(KNodeZlib.constants.ZSTD_c_checksumFlag).toBe(201)
            expect(KNodeZlib.constants.ZSTD_d_windowLogMax).toBe(100)
            expect(KNodeZlib.constants.ZSTD_error_checksum_wrong).toBe(22)

            // Options: level, checksumFlag, dictionary, maxOutputLength
            val dict = KNodeBuffer.from("Zstandard compression test payload ")
            val opts = KNodeZlibOptions(
                level = 5,
                dictionary = dict,
                params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )
            val compWithDict = KNodeZlib.zstdCompressSync(sample, opts)
            expect(KNodeZlib.zstdDecompressSync(compWithDict, opts).toString()).toBe(sample.toString())

            val badChecksumBytes = compWithDict.toByteArray().also {
                it[it.size - 1] = (it[it.size - 1].toInt() xor 0xFF).toByte()
            }
            var checksumErr: KNodeSystemException? = null
            try {
                KNodeZlib.zstdDecompressSync(KNodeBuffer.wrap(badChecksumBytes), opts)
            } catch (err: KNodeSystemException) {
                checksumErr = err
            }
            expect(checksumErr?.code).toBe("ZSTD_error_checksum_wrong")

            expect {
                KNodeZlib.zstdDecompressSync(compWithDict, KNodeZlibOptions(dictionary = dict, maxOutputLength = 16))
            }.toThrow(KNodeSystemException::class)

            // Async & Streaming
            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var asyncRestored: KNodeBuffer? = null
            var streamRestored: KNodeBuffer? = null
            var transformRestored: KNodeBuffer? = null
            var asyncErr: Throwable? = null
            try {
                loop.withCurrent {
                    KNodeZlib.zstdCompress(sample, opts)
                        .thenCompose { c -> KNodeZlib.zstdDecompress(c, opts) }
                        .then { asyncRestored = it }
                        .catchError { asyncErr = it }

                    val enc = KNodeZlib.createZstdCompress(opts)
                    val dec = KNodeZlib.createZstdDecompress(opts)
                    dec.readAll()
                        .then { streamRestored = it }
                        .catchError { asyncErr = it }
                    enc.pipe(dec)
                    enc.write(KNodeBuffer.from("part-1-"))
                    enc.flush().thenCompose {
                        enc.end(KNodeBuffer.from("part-2"))
                    }.catchError { asyncErr = it }

                    val xEnc = KNodeZlib.createZstdCompress()
                    val xDec = KNodeZlib.createZstdDecompress()
                    xEnc.transform(KNodeBuffer.from("xform-1-")).thenCompose { c1 ->
                        xEnc.flushTransform().thenCompose { c2 ->
                            val combined = listOfNotNull(c1, c2)
                            val buf = if (combined.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(combined)
                            xDec.transform(buf).thenCompose { d1 ->
                                xDec.flushTransform().then { d2 ->
                                    val dList = listOfNotNull(d1, d2)
                                    transformRestored = if (dList.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(dList)
                                }
                            }
                        }
                    }.catchError { asyncErr = it }
                }
                loop.run()
                if (asyncErr != null) throw asyncErr!!
                expect(asyncRestored?.toString()).toBe(sample.toString())
                expect(streamRestored?.toString()).toBe("part-1-part-2")
                expect(transformRestored?.toString()).toBe("xform-1-")
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }
        }
    }
}
