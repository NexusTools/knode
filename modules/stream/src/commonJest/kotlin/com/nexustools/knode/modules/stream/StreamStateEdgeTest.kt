package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

private class DemandReadable(
    private val chunks: ArrayDeque<KNodeBuffer?>,
    private val throwOnRead: Throwable? = null,
    options: KNodeStreamOptions = KNodeStreamOptions()
) : Readable(options) {
    var readCalls = 0

    override fun constructRead(size: Int) {
        readCalls++
        if (throwOnRead != null) {
            throw throwOnRead
        }
        if (chunks.isNotEmpty()) {
            push(chunks.removeFirst())
        }
    }

    fun triggerQuietFail(err: Throwable) {
        failQuietlyIfUnhandled(err)
    }
}

@JestSuite("StreamStateEdge")
val streamStateEdgeSuite = jestSuite("StreamStateEdge") {
    describe("ReadableState, WritableState, Duplex, Transform, and DefaultStreamModule edge cases") {
        it("exercises Readable push, pull split/concat, waiters, unshift, pause/resume, and quiet fail") {
            val emptyPull = DemandReadable(ArrayDeque())
            expect(emptyPull.read(0).await()?.length).toBe(0)
            expect(emptyPull.read(-5).await()?.length).toBe(0)
            expect(emptyPull.push(KNodeBuffer.EMPTY)).toBe(true)

            // Waiter resolved directly by subsequent push (both split and full delivery)
            val waiterStream = Readable(KNodeStreamOptions(highWaterMark = 4))
            val p1 = waiterStream.read(2)
            val p2 = waiterStream.read(10)
            expect(waiterStream.push(KNodeBuffer.from("abcd"))).toBe(true)
            expect(p1.await()?.toString()).toBe("ab")
            expect(waiterStream.read(2).await()?.toString()).toBe("cd")

            expect(waiterStream.push(KNodeBuffer.from("ef"))).toBe(true)
            expect(p2.await()?.toString()).toBe("ef")

            // Pending waiter resolved with null on push(null) + duplicate EOF ignored
            val p3 = waiterStream.read(4)
            var endCount = 0
            waiterStream.onEnd { endCount++ }
            expect(waiterStream.push(null)).toBe(false)
            expect(waiterStream.push(null)).toBe(false)
            expect(waiterStream.push(KNodeBuffer.from("after-eof"))).toBe(false)
            expect(waiterStream.push(KNodeBuffer.EMPTY)).toBe(false)
            expect(p3.await()).toBeNull()
            expect(endCount).toBe(1)
            expect(waiterStream.isEnded).toBe(true)
            expect(waiterStream.isReadable).toBe(false)
            expect(waiterStream.read(4).await()).toBeNull()

            // Multi-chunk concatenation + split + EOF on last read
            val concatStream = Readable()
            concatStream.push(KNodeBuffer.from("hel"))
            concatStream.push(KNodeBuffer.from("lo "))
            concatStream.push(KNodeBuffer.from("world"))
            concatStream.push(null)
            expect(concatStream.read(7).await()?.toString()).toBe("hello w")
            expect(concatStream.read(4).await()?.toString()).toBe("orld")
            expect(concatStream.isEnded).toBe(true)
            expect(concatStream.bytesRead).toBe(11L)

            // readAll on already-ended stream + already-errored stream + close before end
            expect(concatStream.readAll().await().length).toBe(0)
            val closedReadable = Readable()
            closedReadable.push(KNodeBuffer.from("partial"))
            val allOnClose = closedReadable.readAll()
            closedReadable.close().await()
            expect(allOnClose.await().toString()).toBe("partial")

            val erroredReadable = Readable()
            erroredReadable.onError { }
            erroredReadable.destroy(KNodeException("boom"))
            expect.suspending { erroredReadable.read(4).await() }.rejects.toThrow()
            expect.suspending { erroredReadable.readAll().await() }.rejects.toThrow()
            expect { erroredReadable.unshift(KNodeBuffer.from("x")) }.toThrow(KNodeException::class)

            // On-demand synchronous flowing loop + pause/resume/unshift empty + failQuietlyIfUnhandled
            val demand = DemandReadable(
                chunks = ArrayDeque(
                    listOf(
                        KNodeBuffer.from("11"),
                        KNodeBuffer.from("22"),
                        null
                    )
                ),
                options = KNodeStreamOptions(highWaterMark = 64, emitClose = false)
            )
            demand.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(demand.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)
            demand.unshift(KNodeBuffer.EMPTY)
            var pauseCount = 0
            var resumeCount = 0
            demand.onPauseOrIgnore { pauseCount++ }
            val received = mutableListOf<String>()
            val dHandle = demand.onData { received.add(it.toString()) }
            demand.resume()
            demand.pause()
            demand.pause()
            demand.resume()
            dHandle.dispose()
            dHandle.dispose()
            expect(received.joinToString("")).toBe("1122")
            expect(demand.isEnded).toBe(true)
            expect(pauseCount).toBe(1)

            val quietErrStream = DemandReadable(ArrayDeque())
            quietErrStream.triggerQuietFail(IllegalStateException("unhandled-quiet"))
            expect(quietErrStream.isDisposed).toBe(true)
            quietErrStream.dispose()

            val throwingRead = DemandReadable(ArrayDeque(), throwOnRead = IllegalStateException("read-boom"))
            expect { throwingRead.read(4) }.toThrow(IllegalStateException::class)
            expect(resumeCount).toBe(0)
        }

        it("exercises Readable pipe backpressure, errors, and premature close") {
            val backpressureSink = object : Writable(KNodeStreamOptions(highWaterMark = 2)) {
                val out = mutableListOf<String>()
                var rejectWrite = false
                var rejectEnd = false

                override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                    if (rejectWrite) return KNodePromise.reject(IllegalStateException("sink-write-fail"))
                    out.add(chunk.toString())
                    return KNodePromise.resolve(Unit)
                }

                override fun finalWrite(): KNodePromise<Unit> {
                    return if (rejectEnd) {
                        KNodePromise.reject(IllegalStateException("sink-end-fail"))
                    } else {
                        KNodePromise.resolve(Unit)
                    }
                }
            }
            val src = Readable()
            src.push(KNodeBuffer.from("abcd"))
            src.push(null)
            val total = src.pipe(backpressureSink, endDestination = false).await()
            expect(total).toBe(4L)
            expect(backpressureSink.isFinished).toBe(false)
            expect(backpressureSink.out.joinToString("")).toBe("abcd")
            backpressureSink.end().await()
            expect(backpressureSink.isFinished).toBe(true)

            // Pipe failure when destination write rejects
            val failSink = object : Writable() {
                override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> =
                    KNodePromise.reject(IllegalStateException("write-rejected"))
            }
            failSink.onError { }
            val failSrc = Readable()
            failSrc.push(KNodeBuffer.from("hi"))
            expect.suspending { failSrc.pipe(failSink).await() }.rejects.toThrow()

            // Pipe failure on premature close
            val prematureSrc = Readable()
            val prematureSink = Writable()
            val prematurePipe = prematureSrc.pipe(prematureSink)
            prematureSrc.close().await()
            expect.suspending { prematurePipe.await() }.rejects.toThrow()

            // Pipe on already-errored readable
            val errored = Readable()
            errored.onError { }
            errored.destroy(IllegalStateException("already-bad"))
            expect.suspending { errored.pipe(Writable()).await() }.rejects.toThrow()
        }

        it("exercises Writable, Duplex, Transform, and DefaultStreamModule pipeline/finished") {
            val w = Writable(KNodeStreamOptions(highWaterMark = 4, autoDestroy = true, emitClose = true))
            w.highWaterMark = 8
            expect(w.highWaterMark).toBe(8)
            w.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(w.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)
            expect(w.write(KNodeBuffer.EMPTY)).toBe(true)
            w.flush().await()
            w.end(KNodeBuffer.from("tail")).await()
            expect(w.isFinished).toBe(true)
            expect(w.isDisposed).toBe(true)
            w.end().await()
            expect { w.write(KNodeBuffer.from("x")) }.toThrow(KNodeException::class)

            val throwWrite = object : Writable() {
                override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
                    throw IllegalStateException("sync-write-err")
                }
            }
            throwWrite.onError { }
            throwWrite.write("abc", KNodeBufferEncoding.UTF8)
            expect.suspending { throwWrite.flush().await() }.rejects.toThrow()
            expect.suspending { throwWrite.end().await() }.rejects.toThrow()
            expect { throwWrite.write("more") }.toThrow(IllegalStateException::class)

            val disposedBeforeEnd = Writable()
            disposedBeforeEnd.close().await()
            expect { disposedBeforeEnd.write("nope") }.toThrow(KNodeException::class)
            expect.suspending { disposedBeforeEnd.end().await() }.rejects.toThrow()

            // Duplex allowHalfOpen = false auto-pushes EOF on end()
            val duplex = Duplex(KNodeStreamOptions(autoDestroy = true), allowHalfOpen = false)
            duplex.highWaterMark = 16
            expect(duplex.highWaterMark).toBe(16)
            duplex.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(duplex.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)
            expect(duplex.isPaused).toBe(true)
            expect(duplex.isReadable).toBe(true)
            expect(duplex.isWritable).toBe(true)
            duplex.write("hello", KNodeBufferEncoding.UTF8)
            duplex.flush().await()
            duplex.end().await()
            expect(duplex.isEnded).toBe(true)
            expect(duplex.isFinished).toBe(true)
            expect(duplex.isDisposed).toBe(true)
            expect(duplex.bytesWritten).toBe(5L)

            val duplexErr = Duplex()
            duplexErr.onError { }
            duplexErr.destroyStream(IllegalStateException("duplex-fail"))
            expect(duplexErr.isDisposed).toBe(true)

            val baseTransform = Transform()
            baseTransform.write("same")
            baseTransform.end().await()
            expect(baseTransform.readAll().await().toString()).toBe("same")

            val failedTransform = Transform()
            failedTransform.onError { }
            failedTransform.fail(IllegalStateException("transform-fail"))
            expect(failedTransform.isDisposed).toBe(true)

            // DefaultStreamModule helpers & pipeline failures
            val emptyReadable = DefaultStreamModule.readableFromBytes(ByteArray(0))
            expect(emptyReadable.readAll().await().length).toBe(0)
            val nullSink = DefaultStreamModule.nullSink()
            DefaultStreamModule.pipeline(
                DefaultStreamModule.readableFromBuffer(KNodeBuffer.from("ok")),
                Transform(),
                destination = nullSink
            ).await()
            DefaultStreamModule.finished(nullSink).await()

            val preCloseSrc = Readable()
            val pipeFail = DefaultStreamModule.pipeline(preCloseSrc, destination = Writable())
            preCloseSrc.close().await()
            expect.suspending { pipeFail.await() }.rejects.toThrow()

            // unshift(non-empty) prepends before queued data + deferred end during in-flight onData delivery
            val unshiftStream = Readable()
            unshiftStream.push(KNodeBuffer.from("tail"))
            unshiftStream.unshift(KNodeBuffer.from("head-"))
            expect(unshiftStream.read(9).await()?.toString()).toBe("head-tail")

            val inFlightStream = Readable()
            var inFlightEndCount = 0
            inFlightStream.onEnd { inFlightEndCount++ }
            inFlightStream.onData {
                inFlightStream.push(null)
            }
            inFlightStream.push(KNodeBuffer.from("one"))
            expect(inFlightEndCount).toBe(1)

            // readAll rejected by onError after readAll() started, and onClose after silent failure
            val errAfterStart = Readable()
            val pendingAll = errAfterStart.readAll()
            errAfterStart.onError { }
            errAfterStart.destroy(IllegalStateException("late-readall-err"))
            expect.suspending { pendingAll.await() }.rejects.toThrow()

            // pipe() when source errors mid-pipe and when destination.end() rejects
            val errMidPipeSrc = Readable()
            val errMidPipe = errMidPipeSrc.pipe(Writable())
            errMidPipeSrc.onError { }
            errMidPipeSrc.destroy(IllegalStateException("mid-pipe-src-fail"))
            expect.suspending { errMidPipe.await() }.rejects.toThrow()

            val rejectEndSink = object : Writable() {
                override fun finalWrite(): KNodePromise<Unit> =
                    KNodePromise.reject(IllegalStateException("sink-end-reject"))
            }
            rejectEndSink.onError { }
            val endFailSrc = Readable()
            val endFailPipe = endFailSrc.pipe(rejectEndSink, endDestination = true)
            endFailSrc.push(KNodeBuffer.from("hi"))
            endFailSrc.push(null)
            expect.suspending { endFailPipe.await() }.rejects.toThrow()

            // DefaultStreamModule.pipeline mid-stage failure destroys all stages (Readable, Duplex/Transform, Writable)
            val pipeXform = object : Transform() {
                override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> =
                    KNodePromise.reject(IllegalStateException("xform-pipe-fail"))
            }
            val pipeSrc = Readable()
            val pipeDst = Writable()
            pipeSrc.onError { }
            pipeXform.onError { }
            pipeDst.onError { }
            val failedPipeline = DefaultStreamModule.pipeline(pipeSrc, pipeXform, destination = pipeDst)
            pipeSrc.push(KNodeBuffer.from("boom"))
            expect.suspending { failedPipeline.await() }.rejects.toThrow()
            expect(pipeSrc.isDisposed).toBe(true)
            expect(pipeDst.isDisposed).toBe(true)
        }
    }
}

private fun Readable.onPauseOrIgnore(listener: () -> Unit) {
    on("pause", com.nexustools.knode.events.KNodeEventListener { listener() })
}
