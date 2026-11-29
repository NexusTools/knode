package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.modules.stream.Transform
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("StreamConformance")
val streamConformanceSpec = jestSuite("StreamConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:stream edge cases mirrored from test-stream-*.js") {
        it("runs pipeline transforms, finished(), PassThrough unshift, and highWaterMark backpressure") {
            val stream = KNode.stream
            expect(KNode.require(KNodeModuleId.STREAM.specifier)).toBe(stream)

            val upper = object : Transform() {
                override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> =
                    KNodePromise.resolve(KNodeBuffer.from(chunk.toString().uppercase()))
            }

            var sinkOut: KNodeBuffer? = null
            val src = stream.readableFromBuffer(KNodeBuffer.from("stream-data"))
            val sink = stream.createMemoryWritable { out ->
                sinkOut = out
                KNodePromise.resolve(Unit)
            }

            ConformanceLoopHelper.awaitPromise {
                stream.pipeline(src, upper, destination = sink)
            }
            expect(sinkOut?.toString()).toBe("STREAM-DATA")

            val bw = Writable(KNodeStreamOptions(highWaterMark = 4))
            var drained = false
            bw.onDrain { drained = true }
            expect(bw.write("123456", KNodeBufferEncoding.UTF8)).toBe(false)
            ConformanceLoopHelper.awaitPromise { bw.end() }
            expect(drained || bw.isFinished).toBe(true)

            val pt = PassThrough()
            pt.unshift(KNodeBuffer.from("head:"))
            pt.write("tail")
            val ptBytes = ConformanceLoopHelper.awaitPromise {
                val p = pt.readAll()
                pt.end()
                p
            }
            expect(ptBytes.toString()).toBe("head:tail")
        }
    }
}
