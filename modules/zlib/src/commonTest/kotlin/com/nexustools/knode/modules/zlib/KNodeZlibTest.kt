package com.nexustools.knode.modules.zlib

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeZlibTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun syncAndAsyncCompressionRoundTripsAcrossAllFormats() {
        val sample = KNodeBuffer.from("Hello KNode zlib compression! ".repeat(20))
        val gz: KNodeBuffer
        try {
            gz = KNodeZlib.gzipSync(sample)
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.ZLIB, err.moduleId)
            return
        }

        assertEquals(sample.toString(), KNodeZlib.gunzipSync(gz).toString())

        val df = KNodeZlib.deflateSync(sample)
        assertEquals(sample.toString(), KNodeZlib.inflateSync(df).toString())

        val raw = KNodeZlib.deflateRawSync(sample)
        assertEquals(sample.toString(), KNodeZlib.inflateRawSync(raw).toString())

        val br = KNodeZlib.brotliCompressSync(sample)
        assertEquals(sample.toString(), KNodeZlib.brotliDecompressSync(br).toString())

        val emptyBr = KNodeZlib.brotliCompressSync(KNodeBuffer.EMPTY)
        assertContentEquals(ByteArray(0), KNodeZlib.brotliDecompressSync(emptyBr).toByteArray())

        val loop = KNodeEventLoop.current()
        var asyncOut: KNodeBuffer? = null
        var asyncErr: Throwable? = null
        loop.withCurrent {
            KNodeZlib.gzip(sample)
                .thenCompose { compressed -> KNodeZlib.gunzip(compressed) }
                .then { restored -> asyncOut = restored }
                .catchError { err -> asyncErr = err }
        }
        loop.run()
        if (asyncErr != null) throw asyncErr!!
        assertEquals(sample.toString(), asyncOut?.toString())

        var streamedOut: KNodeBuffer? = null
        var streamErr: Throwable? = null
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
        assertEquals(sample.toString(), streamedOut?.toString())

        KNodeModuleRegistry.registerProvider(KNodeZlibModuleProvider)
        assertSame(KNodeZlib, KNode.zlib)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.ZLIB))
    }
}
