package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("ZlibConformance")
val zlibConformanceSpec = jestSuite("ZlibConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:zlib edge cases mirrored from test-zlib-*.js") {
        it("exposes standard constants and round-trips async gzip/deflate/deflateRaw and streaming pipes") {
            val zlib = KNode.zlib
            expect(KNode.require(KNodeModuleId.ZLIB.specifier)).toBe(zlib)
            expect(zlib.constants.Z_FINISH).toBe(KNodeZlibConstants.Z_FINISH)
            expect(zlib.constants.Z_BEST_COMPRESSION).toBe(9)

            val sample = KNodeBuffer.from("Node.js zlib conformance payload! ".repeat(16))

            val gzipOut = ConformanceLoopHelper.awaitPromise {
                zlib.gzip(sample).thenCompose { compressed -> zlib.gunzip(compressed) }
            }
            expect(gzipOut.toString()).toBe(sample.toString())

            val deflateOut = ConformanceLoopHelper.awaitPromise {
                zlib.deflate(sample).thenCompose { compressed -> zlib.inflate(compressed) }
            }
            expect(deflateOut.toString()).toBe(sample.toString())

            val rawOut = ConformanceLoopHelper.awaitPromise {
                zlib.deflateRaw(sample).thenCompose { compressed -> zlib.inflateRaw(compressed) }
            }
            expect(rawOut.toString()).toBe(sample.toString())

            val streamed = ConformanceLoopHelper.awaitPromise {
                val gz = zlib.createGzip()
                val gunz = zlib.createGunzip()
                val readPromise = gunz.readAll()
                gz.pipe(gunz, endDestination = true)
                gz.end(sample)
                readPromise
            }
            expect(streamed.toString()).toBe(sample.toString())
        }

        it("supports sync gzip/deflate/brotli round-trips and empty payloads or rejects sync on browser") {
            val zlib = KNode.zlib
            val sample = KNodeBuffer.from("Sync zlib & brotli verification! ".repeat(12))

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { zlib.gzipSync(sample) }.toThrow(KNodeUnsupportedCapabilityException::class)
                expect { zlib.brotliCompressSync(sample) }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            expect(zlib.gunzipSync(zlib.gzipSync(sample)).toString()).toBe(sample.toString())
            expect(zlib.inflateSync(zlib.deflateSync(sample)).toString()).toBe(sample.toString())
            expect(zlib.inflateRawSync(zlib.deflateRawSync(sample)).toString()).toBe(sample.toString())
            try {
                expect(zlib.brotliDecompressSync(zlib.brotliCompressSync(sample)).toString()).toBe(sample.toString())
                expect(zlib.brotliDecompressSync(zlib.brotliCompressSync(KNodeBuffer.EMPTY)).length).toBe(0)
            } catch (err: KNodeUnsupportedCapabilityException) {
                expect(err.capability).toBe("brotli")
            }
        }
    }
}
