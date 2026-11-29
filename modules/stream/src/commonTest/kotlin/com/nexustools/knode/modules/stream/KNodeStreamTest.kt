package com.nexustools.knode.modules.stream

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeStreamTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun pipelineAndTransformsOperateWithBackpressureAndFinished() {
        val loop = KNodeEventLoop.current()
        val upperTransform = object : Transform() {
            override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> =
                KNodePromise.resolve(KNodeBuffer.from(chunk.toString().uppercase()))
        }
        var committed: KNodeBuffer? = null
        var pipelineErr: Throwable? = null
        val src = KNodeStream.readableFromBuffer(KNodeBuffer.from("hello stream world"))
        val sink = KNodeStream.createMemoryWritable { out ->
            committed = out
            KNodePromise.resolve(Unit)
        }

        loop.withCurrent {
            KNodeStream.promises.pipeline(src, upperTransform, destination = sink)
                .catchError { pipelineErr = it }
        }
        loop.run()
        if (pipelineErr != null) throw pipelineErr!!
        assertEquals("HELLO STREAM WORLD", committed?.toString())

        // Test highWaterMark backpressure and drain event
        val slowWrites = mutableListOf<String>()
        val bwWritable = Writable(KNodeStreamOptions(highWaterMark = 5))
        var drained = false
        bwWritable.onDrain { drained = true }
        assertFalse(bwWritable.write("123456", KNodeBufferEncoding.UTF8))
        loop.withCurrent {
            bwWritable.end().then { slowWrites.add("done") }
        }
        loop.run()
        assertTrue(drained || bwWritable.isFinished)

        // Test PassThrough & Readable unshift
        val pt = PassThrough()
        pt.unshift(KNodeBuffer.from("prefix-"))
        pt.write("body")
        var ptOut: KNodeBuffer? = null
        loop.withCurrent {
            pt.readAll().then { ptOut = it }
            pt.end()
        }
        loop.run()
        assertEquals("prefix-body", ptOut?.toString())

        KNodeModuleRegistry.registerProvider(KNodeStreamModuleProvider)
        assertSame(KNodeStream, KNode.stream)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.STREAM))
    }
}
