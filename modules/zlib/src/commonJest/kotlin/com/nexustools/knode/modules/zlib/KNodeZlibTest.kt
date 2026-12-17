package com.nexustools.knode.modules.zlib

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeZlib")
val knodeZlibSuite = jestSuite("KNodeZlib") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodeZlib") {
        it("syncAndAsyncCompressionRoundTripsAcrossAllFormats") {
            val sample = KNodeBuffer.from("Hello KNode zlib compression! ".repeat(20))
            val gz: KNodeBuffer
            try {
                gz = KNodeZlib.gzipSync(sample)
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.ZLIB)
                return@it
            }

            expect(KNodeZlib.gunzipSync(gz).toString()).toBe(sample.toString())

            val df = KNodeZlib.deflateSync(sample)
            expect(KNodeZlib.inflateSync(df).toString()).toBe(sample.toString())

            val raw = KNodeZlib.deflateRawSync(sample)
            expect(KNodeZlib.inflateRawSync(raw).toString()).toBe(sample.toString())

            try {
                val br = KNodeZlib.brotliCompressSync(sample)
                expect(KNodeZlib.brotliDecompressSync(br).toString()).toBe(sample.toString())

                val emptyBr = KNodeZlib.brotliCompressSync(KNodeBuffer.EMPTY)
                expect(KNodeZlib.brotliDecompressSync(emptyBr).toByteArray()).toEqual(ByteArray(0))
            } catch (err: KNodeUnsupportedCapabilityException) {
                expect(err.capability).toBe("brotli")
            }

            val loop = KNodeEventLoop()
            val prevLoop = KNodeEventLoop.setCurrent(loop)
            var asyncOut: KNodeBuffer? = null
            var asyncErr: Throwable? = null
            var streamedOut: KNodeBuffer? = null
            var streamErr: Throwable? = null
            try {
                loop.withCurrent {
                    KNodeZlib.gzip(sample)
                        .thenCompose { compressed -> KNodeZlib.gunzip(compressed) }
                        .then { restored -> asyncOut = restored }
                        .catchError { err -> asyncErr = err }
                }
                loop.run()
                if (asyncErr != null) throw asyncErr!!
                expect(asyncOut?.toString()).toBe(sample.toString())

                loop.withCurrent {
                    val gzipStream = KNodeZlib.createGzip()
                    val gunzipStream = KNodeZlib.createGunzip()
                    gunzipStream.readAll()
                        .then { buf -> streamedOut = buf }
                        .catchError { err -> streamErr = err }
                    gzipStream.pipe(gunzipStream)
                    gzipStream.end(sample)
                }
                loop.run()
                if (streamErr != null) throw streamErr!!
                expect(streamedOut?.toString()).toBe(sample.toString())
            } finally {
                KNodeEventLoop.setCurrent(prevLoop)
            }

            KNodeModuleRegistry.registerProvider(KNodeZlibModuleProvider)
            expect(KNode.zlib).toBe(KNodeZlib)
            expect(KNode.isModuleLoaded(KNodeModuleId.ZLIB)).toBe(true)
        }
    }
}
