@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.zlib.KNodeZstdCodec
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.random.Random

@JestSuite("NodeJsZstdInterop")
val nodeJsZstdInteropSuite = jestSuite("NodeJsZstdInterop") {
    describe("NodeJsZlibModule <-> KNodeZstdCodec Interop") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("roundTripsEmptyRleTextRandomMultiBlockAndConcatenatedBidirectionally") {
            val zlib = KNode.zlib

            val payloads = listOf(
                ByteArray(0),
                ByteArray(4096) { 'R'.code.toByte() },
                "Node.js libzstd <-> KNodeZstdCodec RFC 8878 interop! ".repeat(80).encodeToByteArray(),
                Random(1337).nextBytes(2048),
                ByteArray(280_000) { idx ->
                    if (idx < 140_000) ((idx % 19) + 65).toByte() else ((idx * 17) and 0xFF).toByte()
                }
            )

            for ((idx, payload) in payloads.withIndex()) {
                val opts = KNodeZlibOptions(
                    level = if (idx % 2 == 0) 3 else 7,
                    params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
                )

                // KNodeZstdCodec -> Node.js libzstd
                val ktCompressed = KNodeZstdCodec.compress(
                    input = payload,
                    level = opts.level,
                    params = opts.params
                )
                val nodeDecoded = zlib.zstdDecompressSync(KNodeBuffer.wrap(ktCompressed)).toByteArray()
                expect(nodeDecoded).toEqual(payload)

                // Node.js libzstd -> KNodeZstdCodec
                val nodeCompressed = zlib.zstdCompressSync(KNodeBuffer.wrap(payload), opts).toByteArray()
                val ktDecoded = KNodeZstdCodec.decompress(nodeCompressed)
                expect(ktDecoded).toEqual(payload)
            }

            // Concatenated multi-frame interoperability
            val p1 = "frame-one-content-".repeat(25).encodeToByteArray()
            val p2 = "frame-two-content-".repeat(25).encodeToByteArray()
            val ktConcat = KNodeZstdCodec.compress(p1) + KNodeZstdCodec.compress(p2)
            expect(zlib.zstdDecompressSync(KNodeBuffer.wrap(ktConcat)).toByteArray()).toEqual(p1 + p2)

            val nodeConcat = zlib.zstdCompressSync(KNodeBuffer.wrap(p1)).toByteArray() +
                zlib.zstdCompressSync(KNodeBuffer.wrap(p2)).toByteArray()
            expect(KNodeZstdCodec.decompress(nodeConcat)).toEqual(p1 + p2)
        }

        it("interoperatesOnDictionariesChecksumsMaxOutputLengthAsyncAndStreams") {
            val zlib = KNode.zlib

            // Raw dictionary bidirectional round-trip
            val dict = KNodeBuffer.from("shared-zstd-dictionary-prefix-0123456789abcdef ".repeat(4))
            val sample = KNodeBuffer.from("shared-zstd-dictionary-prefix-0123456789abcdef delta-payload-content")
            val dictOpts = KNodeZlibOptions(
                dictionary = dict,
                params = mapOf(KNodeZlibConstants.ZSTD_c_checksumFlag to 1)
            )

            val dictDecompressOpts = KNodeZlibOptions(dictionary = dict)
            val ktWithDict = KNodeZstdCodec.compress(
                sample.toByteArray(),
                dictionary = dict.toByteArray(),
                params = dictOpts.params
            )
            expect(zlib.zstdDecompressSync(KNodeBuffer.wrap(ktWithDict), dictDecompressOpts).toString()).toBe(sample.toString())

            val nodeWithDict = zlib.zstdCompressSync(sample, dictOpts).toByteArray()
            expect(KNodeZstdCodec.decompress(nodeWithDict, dictionary = dict.toByteArray())).toEqual(sample.toByteArray())

            // Corrupt checksum triggers ZSTD_error_checksum_wrong in both directions
            val badNodeBytes = nodeWithDict.copyOf().apply {
                this[size - 1] = (this[size - 1].toInt() xor 0xFF).toByte()
            }
            var ktErr: KNodeSystemException? = null
            try {
                KNodeZstdCodec.decompress(badNodeBytes, dictionary = dict.toByteArray())
            } catch (err: KNodeSystemException) {
                ktErr = err
            }
            expect(ktErr?.code).toBe("ZSTD_error_checksum_wrong")
            expect(ktErr?.errno).toBe(22)

            val badKtBytes = ktWithDict.copyOf().apply {
                this[size - 1] = (this[size - 1].toInt() xor 0xFF).toByte()
            }
            var nodeErr: KNodeSystemException? = null
            try {
                zlib.zstdDecompressSync(KNodeBuffer.wrap(badKtBytes), dictDecompressOpts)
            } catch (err: KNodeSystemException) {
                nodeErr = err
            }
            expect(nodeErr?.code).toBe("ZSTD_error_checksum_wrong")

            // maxOutputLength enforcement
            expect {
                zlib.zstdDecompressSync(KNodeBuffer.wrap(ktWithDict), KNodeZlibOptions(dictionary = dict, maxOutputLength = 8))
            }.toThrow()
            expect {
                KNodeZstdCodec.decompress(nodeWithDict, dictionary = dict.toByteArray(), maxOutputLength = 8)
            }.toThrow(KNodeSystemException::class)

            // Async & Streaming (verify default finishFlush=Z_FINISH=4 guard does not crash node:zlib!)
            val asyncCompressed = zlib.zstdCompress(sample, dictOpts).await()
            val asyncRestored = zlib.zstdDecompress(asyncCompressed, dictDecompressOpts).await()
            expect(asyncRestored.toString()).toBe(sample.toString())

            val enc = zlib.createZstdCompress(KNodeZlibOptions(level = 4))
            val dec = zlib.createZstdDecompress()
            val streamFuture = dec.readAll()
            enc.pipe(dec)
            enc.write(KNodeBuffer.from("stream-chunk-1-"))
            enc.end(KNodeBuffer.from("stream-chunk-2"))
            val streamedRestored = streamFuture.await()
            expect(streamedRestored.toString()).toBe("stream-chunk-1-stream-chunk-2")
        }
    }
}
