package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("WebstreamsConformance")
val webstreamsConformanceSpec = jestSuite("WebstreamsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:stream/web ReadableStream, WritableStream, TransformStream, and QueuingStrategies") {
        it("validates ByteLengthQueuingStrategy and CountQueuingStrategy") {
            val ws = KNode.webstreams
            expect(KNode.require(KNodeModuleId.WEBSTREAMS.specifier)).toBe(ws)

            val byteStrat = ws.createByteLengthQueuingStrategy(16)
            expect(byteStrat.highWaterMark).toBe(16)
            expect(byteStrat.size(KNodeBuffer.from("abcd"))).toBe(4)

            val countStrat = ws.createCountQueuingStrategy(4)
            expect(countStrat.highWaterMark).toBe(4)
            expect(countStrat.size(KNodeBuffer.from("anything"))).toBe(1)
        }

        it("pipes ReadableStream through TransformStream into WritableStream and supports tee()") {
            val ws = KNode.webstreams
            val chunks = listOf("hello ", "web", "streams")
            var idx = 0

            val readable = ws.createReadableStream(
                object : KNodeWebReadableSource {
                    override fun pull(
                        enqueue: (KNodeBuffer) -> Unit,
                        close: () -> Unit,
                        error: (Throwable) -> Unit
                    ): KNodePromise<Unit>? {
                        if (idx < chunks.size) {
                            enqueue(KNodeBuffer.from(chunks[idx++]))
                        } else {
                            close()
                        }
                        return null
                    }
                }
            )

            val transform = ws.createTransformStream(
                object : KNodeWebTransformer {
                    override fun transform(chunk: KNodeBuffer, enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        enqueue(KNodeBuffer.from(chunk.toString().uppercase()))
                        return null
                    }
                }
            )

            val received = StringBuilder()
            var sinkClosed = false
            val writable = ws.createWritableStream(
                object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit>? {
                        received.append(chunk.toString())
                        return null
                    }

                    override fun close(): KNodePromise<Unit>? {
                        sinkClosed = true
                        return null
                    }
                }
            )

            ConformanceLoopHelper.awaitPromise {
                readable.pipeThrough(transform).pipeTo(writable)
            }
            expect(sinkClosed).toBe(true)
            expect(received.toString()).toBe("HELLO WEBSTREAMS")

            // Test tee() and reader locking
            val teeSource = ws.createReadableStream(
                object : KNodeWebReadableSource {
                    override fun start(
                        enqueue: (KNodeBuffer) -> Unit,
                        close: () -> Unit,
                        error: (Throwable) -> Unit
                    ): KNodePromise<Unit>? {
                        enqueue(KNodeBuffer.from("part-1"))
                        enqueue(KNodeBuffer.from("part-2"))
                        close()
                        return null
                    }
                }
            )
            val (branchA, branchB) = teeSource.tee()
            expect(teeSource.locked).toBe(true)
            expect { teeSource.getReader() }.toThrow(KNodeException::class)

            val readerA = branchA.getReader()
            val readerB = branchB.getReader()
            val a1 = ConformanceLoopHelper.awaitPromise { readerA.read() }
            val a2 = ConformanceLoopHelper.awaitPromise { readerA.read() }
            val aDone = ConformanceLoopHelper.awaitPromise { readerA.read() }
            val b1 = ConformanceLoopHelper.awaitPromise { readerB.read() }
            val b2 = ConformanceLoopHelper.awaitPromise { readerB.read() }
            val bDone = ConformanceLoopHelper.awaitPromise { readerB.read() }

            expect(a1.value?.toString()).toBe("part-1")
            expect(a2.value?.toString()).toBe("part-2")
            expect(aDone.done).toBe(true)
            expect(b1.value?.toString()).toBe("part-1")
            expect(b2.value?.toString()).toBe("part-2")
            expect(bDone.done).toBe(true)
        }
    }
}
