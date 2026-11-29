package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeWebstreamsTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun pipeThroughAndPipeToTransformAndDrainChunks() {
        val loop = KNodeEventLoop()
        val collected = StringBuilder()
        var pipeDone = false

        loop.withCurrent {
            val source = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    private val chunks = ArrayDeque(listOf("hello ", "web", "streams"))
                    override fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? {
                        if (chunks.isNotEmpty()) {
                            enqueue(KNodeBuffer.from(chunks.removeFirst()))
                        } else {
                            close()
                        }
                        return null
                    }
                },
                eventLoop = loop
            )

            val upperTransform = TransformStream(
                transformer = object : KNodeWebTransformer {
                    override fun transform(chunk: KNodeBuffer, enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        enqueue(KNodeBuffer.from(chunk.toString().uppercase()))
                        return null
                    }

                    override fun flush(enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        enqueue(KNodeBuffer.from("!"))
                        return null
                    }
                },
                eventLoop = loop
            )

            val sink = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit>? {
                        collected.append(chunk.toString())
                        return null
                    }
                },
                eventLoop = loop
            )

            source.pipeThrough(upperTransform).pipeTo(sink).then {
                pipeDone = true
            }
        }
        loop.run()

        assertTrue(pipeDone)
        assertEquals("HELLO WEBSTREAMS!", collected.toString())
    }

    @Test
    fun teeAndByobReaderHandlePartialViewsAndStrategies() {
        val byteStrat = ByteLengthQueuingStrategy(16)
        val countStrat = CountQueuingStrategy(4)
        assertEquals(5, byteStrat.size(KNodeBuffer.from("12345")))
        assertEquals(1, countStrat.size(KNodeBuffer.from("12345")))

        val loop = KNodeEventLoop()
        val branch1Out = StringBuilder()
        val branch2Out = StringBuilder()
        val byobFirst = StringBuilder()
        val byobSecond = StringBuilder()

        loop.withCurrent {
            val rs = ReadableStream(eventLoop = loop)
            rs.enqueue(KNodeBuffer.from("abc"))
            rs.enqueue(KNodeBuffer.from("def"))
            rs.close()

            val (b1, b2) = rs.tee()
            assertTrue(rs.locked)
            val r1 = b1.getReader()
            val r2 = b2.getReader()

            fun drain(reader: com.nexustools.knode.api.KNodeWebReadableStreamReader, out: StringBuilder) {
                reader.read().then { res ->
                    if (!res.done && res.value != null) {
                        out.append(res.value.toString())
                        drain(reader, out)
                    }
                }
            }
            drain(r1, branch1Out)
            drain(r2, branch2Out)

            val byobStream = ReadableStream(eventLoop = loop)
            byobStream.enqueue(KNodeBuffer.from("HELLO"))
            byobStream.close()
            val byobReader = byobStream.getBYOBReader()
            byobReader.read(KNodeBuffer.alloc(2)).then { first ->
                byobFirst.append(first.value?.toString().orEmpty())
                byobReader.read(KNodeBuffer.alloc(10)).then { second ->
                    byobSecond.append(second.value?.toString().orEmpty())
                    byobReader.releaseLock()
                    assertFalse(byobStream.locked)
                }
            }
        }
        loop.run()

        assertEquals("abcdef", branch1Out.toString())
        assertEquals("abcdef", branch2Out.toString())
        assertEquals("HE", byobFirst.toString())
        assertEquals("LLO", byobSecond.toString())

        KNodeModuleRegistry.registerProvider(KNodeWebstreamsModuleProvider)
        assertSame(KNodeWebstreams, KNode.webstreams)
        assertSame(KNodeWebstreams, KNode.require(KNodeModuleId.WEBSTREAMS.specifier))
    }
}
