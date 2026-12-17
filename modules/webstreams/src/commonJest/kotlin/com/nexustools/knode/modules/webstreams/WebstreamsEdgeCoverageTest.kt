package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

@JestSuite("WebstreamsEdgeCoverage")
val webstreamsEdgeCoverageSuite = jestSuite("WebstreamsEdgeCoverage") {
    describe("ReadableStream, WritableStream, TransformStream, and DefaultWebstreamsModule edge cases") {
        it("covers ReadableStream BYOB, queued close, start error, locked errors, pipeTo flags, and tee cancel") {
            expect(KNodeWebstreamsModuleProvider.moduleId).toBe(KNodeModuleId.WEBSTREAMS)
            expect(KNodeWebstreamsModuleProvider.create()).toBe(KNodeWebstreams)

            val loop = KNodeEventLoop()
            var startErr: Throwable? = null
            var readErr: Throwable? = null
            var slice1: KNodeWebStreamReadResult? = null
            var slice2: KNodeWebStreamReadResult? = null
            var eof: KNodeWebStreamReadResult? = null
            var byobClosed = false
            var cancelLockedErr: Throwable? = null
            var pendingVal: String? = null
            var restVal: String? = null
            var brCanceled = false
            var pipeAbortErr: Throwable? = null
            val seenB = StringBuilder()
            var pipeBClosed = false
            var canceledSource = false
            var teeCancelDone = false

            val errStart = loop.withCurrent {
                val s = ReadableStream(
                    underlyingSource = object : KNodeWebReadableSource {
                        override fun start(
                            enqueue: (KNodeBuffer) -> Unit,
                            close: () -> Unit,
                            error: (Throwable) -> Unit
                        ): KNodePromise<Unit>? {
                            throw IllegalStateException("start-failed")
                        }
                    },
                    eventLoop = loop
                )
                expect(s.desiredSize).toBeNull()
                val errReader = s.getReader()
                errReader.closed.catchError { startErr = it }
                errReader.read().then(onFulfilled = {}, onRejected = { readErr = it })
                loop.run()
                errReader.releaseLock()
                s
            }
            expect(errStart.desiredSize).toBeNull()
            expect(startErr).toBeNotNull()
            expect(readErr).toBeNotNull()

            // 2. Enqueue while closed/errored throws ERR_INVALID_STATE; locked getReader/getBYOBReader/cancel fail
            val closedStream = ReadableStream(eventLoop = loop)
            closedStream.enqueue(KNodeBuffer.from("abcd"))
            closedStream.close()
            expect(closedStream.desiredSize).toBe(0)
            expect { closedStream.enqueue(KNodeBuffer.from("late")) }.toThrow(KNodeException::class)

            val byobReader = closedStream.getBYOBReader()
            expect(closedStream.locked).toBe(true)
            expect { closedStream.getReader() }.toThrow(KNodeException::class)
            expect { closedStream.getBYOBReader() }.toThrow(KNodeException::class)
            loop.withCurrent {
                closedStream.cancel().catchError { cancelLockedErr = it }
                byobReader.read(KNodeBuffer.alloc(2)).then { slice1 = it }
                byobReader.read(KNodeBuffer.alloc(2)).then { slice2 = it }
                byobReader.read(KNodeBuffer.alloc(2)).then { eof = it }
                byobReader.closed.then { byobClosed = true }
            }
            loop.run()
            expect(slice1?.value?.toString()).toBe("ab")
            expect(slice2?.value?.toString()).toBe("cd")
            expect(eof?.done).toBe(true)
            expect(byobClosed).toBe(true)
            expect(closedStream.desiredSize).toBe(0)
            expect(cancelLockedErr).toBeNotNull()
            byobReader.releaseLock()

            // 3. Pending BYOB read fulfilled by subsequent enqueue (splitting remainder)
            val pendingByobStream = ReadableStream(eventLoop = loop)
            val br = pendingByobStream.getBYOBReader()
            loop.withCurrent {
                br.read(KNodeBuffer.alloc(2)).then { pendingVal = it.value?.toString() }
                pendingByobStream.enqueue(KNodeBuffer.from("wxyz"))
                br.read(KNodeBuffer.alloc(4)).then { restVal = it.value?.toString() }
                br.cancel().then { brCanceled = true }
            }
            loop.run()
            expect(pendingVal).toBe("wx")
            expect(restVal).toBe("yz")
            expect(brCanceled).toBe(true)

            // 4. pipeTo pre-aborted signal with preventAbort/preventCancel
            val ctl = KNodeAbortController()
            ctl.abort(KNodeException("pre-abort", code = "ABORT_ERR"))
            val srcA = ReadableStream(eventLoop = loop)
            val dstA = WritableStream(eventLoop = loop)
            loop.withCurrent {
                srcA.pipeTo(dstA, signal = ctl.signal, preventAbort = false, preventCancel = false).catchError {
                    pipeAbortErr = it
                }
            }
            loop.run()
            expect(pipeAbortErr).toBeNotNull()
            expect(srcA.locked).toBe(false)
            expect(dstA.locked).toBe(false)

            // 5. pipeTo preventClose=true leaves destination writable
            val srcB = ReadableStream(eventLoop = loop)
            srcB.enqueue(KNodeBuffer.from("chunk"))
            srcB.close()
            val dstB = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit>? {
                        seenB.append(chunk.toString())
                        return null
                    }
                },
                eventLoop = loop
            )
            loop.withCurrent {
                srcB.pipeTo(dstB, preventClose = true).then { pipeBClosed = true }
            }
            loop.run()
            expect(pipeBClosed).toBe(true)
            expect(seenB.toString()).toBe("chunk")
            expect(dstB.desiredSize).toBe(1)

            // 6. tee() where both branches are canceled propagates composite cancel to source
            val teeSrc = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit>? {
                        canceledSource = true
                        return null
                    }
                },
                eventLoop = loop
            )
            var b1CancelSeen = false
            loop.withCurrent {
                val (b1, b2) = teeSrc.tee()
                b1.cancel(IllegalStateException("c1")).then(
                    onFulfilled = { b1CancelSeen = true },
                    onRejected = { b1CancelSeen = true }
                )
                b2.cancel(IllegalStateException("c2")).then { teeCancelDone = true }
            }
            loop.run()
            expect(b1CancelSeen).toBe(true)
            expect(teeCancelDone).toBe(true)
            expect(canceledSource).toBe(true)
        }

        it("covers WritableStream and TransformStream error, abort, and factory edge cases") {
            val loop = KNodeEventLoop()

            // 1. WritableStream write/close failures, locked close/abort, and abort during erroring
            val failingSink = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun start(): KNodePromise<Unit>? {
                        throw IllegalStateException("sink-start-fail")
                    }
                },
                eventLoop = loop
            )
            expect(failingSink.desiredSize).toBeNull()
            val fw = failingSink.getWriter()
            var fwClosedErr: Throwable? = null
            var fwReadyErr: Throwable? = null
            var fwWriteErr: Throwable? = null
            var lockedCloseErr: Throwable? = null
            var lockedAbortErr: Throwable? = null
            loop.withCurrent {
                fw.closed.catchError { fwClosedErr = it }
                fw.ready.catchError { fwReadyErr = it }
                fw.write(KNodeBuffer.from("x")).catchError { fwWriteErr = it }
                expect(failingSink.locked).toBe(true)
                failingSink.close().catchError { lockedCloseErr = it }
                failingSink.abort().catchError { lockedAbortErr = it }
            }
            loop.run()
            expect(fwClosedErr).toBeNotNull()
            expect(fwReadyErr).toBeNotNull()
            expect(fwWriteErr).toBeNotNull()
            expect(lockedCloseErr).toBeNotNull()
            expect(lockedAbortErr).toBeNotNull()
            fw.releaseLock()

            // 2. WritableStream write throws synchronously, close rejects, abort resolves when errored
            val wWriteFail = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit>? {
                        throw IllegalStateException("sync-write-boom")
                    }
                },
                eventLoop = loop
            )
            val w1 = wWriteFail.getWriter()
            var w1ClosedErr: Throwable? = null
            var w1ReadyResolved = false
            var w1ReadyErr: Throwable? = null
            var writeReject: Throwable? = null
            var wAbortDone = false
            loop.withCurrent {
                w1.closed.catchError { w1ClosedErr = it }
                w1.ready.then(onFulfilled = { w1ReadyResolved = true }, onRejected = { w1ReadyErr = it })
                w1.write(KNodeBuffer.from("data")).catchError { writeReject = it }
            }
            loop.run()
            expect(writeReject).toBeNotNull()
            expect(w1ClosedErr).toBeNotNull()
            expect(w1ReadyResolved).toBe(true)
            expect(w1ReadyErr).toBeNull()
            w1.releaseLock()
            loop.withCurrent {
                wWriteFail.abort(null).then { wAbortDone = true }
            }
            loop.run()
            expect(wAbortDone).toBe(true)

            val closeFail = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun close(): KNodePromise<Unit>? {
                        throw IllegalStateException("close-boom")
                    }
                },
                eventLoop = loop
            )
            var closeReject: Throwable? = null
            loop.withCurrent {
                closeFail.close().catchError { closeReject = it }
            }
            loop.run()
            expect(closeReject).toBeNotNull()

            // 3. TransformStream throwing in transform and start
            val throwTransform = TransformStream(
                transformer = object : KNodeWebTransformer {
                    override fun transform(chunk: KNodeBuffer, enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        throw IllegalStateException("xform-err")
                    }
                },
                eventLoop = loop
            )
            var twClosedErr: Throwable? = null
            var twReadyErr: Throwable? = null
            var xformErr: Throwable? = null
            val tw = loop.withCurrent {
                val writer = throwTransform.writable.getWriter()
                writer.closed.catchError { twClosedErr = it }
                writer.write(KNodeBuffer.from("x")).catchError { xformErr = it }
                // After backpressure makes ready pending, transform failure rejects ready too
                writer.ready.catchError { twReadyErr = it }
                writer
            }
            loop.run()
            expect(xformErr).toBeNotNull()
            expect(twClosedErr).toBeNotNull()
            expect(twReadyErr).toBeNotNull()
            tw.releaseLock()

            val throwStartTransform = TransformStream(
                transformer = object : KNodeWebTransformer {
                    override fun start(enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        throw IllegalStateException("xform-start-err")
                    }
                },
                eventLoop = loop
            )
            val tr = throwStartTransform.readable.getReader()
            var startXformErr: Throwable? = null
            var trReadErr: Throwable? = null
            loop.withCurrent {
                tr.closed.catchError { startXformErr = it }
                tr.read().then(onFulfilled = {}, onRejected = { trReadErr = it })
            }
            loop.run()
            expect(startXformErr).toBeNotNull()
            expect(trReadErr).toBeNotNull()
            tr.releaseLock()

            // 4. DefaultWebstreamsModule factory methods + queuing strategies
            val bqs = DefaultWebstreamsModule.createByteLengthQueuingStrategy(16)
            val cqs = DefaultWebstreamsModule.createCountQueuingStrategy(2)
            expect(bqs.size(KNodeBuffer.from("abc"))).toBe(3)
            expect(cqs.size(KNodeBuffer.from("abc"))).toBe(1)

            val rsStrategy = ReadableStream(queuingStrategy = cqs, eventLoop = loop)
            val wsStrategy = WritableStream(queuingStrategy = bqs, eventLoop = loop)
            expect(rsStrategy.desiredSize).toBe(2)
            expect(wsStrategy.desiredSize).toBe(16)

            var tsPassVal: String? = null
            var tsDone = false
            loop.withCurrent {
                val rs = DefaultWebstreamsModule.createReadableStream()
                val ws = DefaultWebstreamsModule.createWritableStream()
                val ts = DefaultWebstreamsModule.createTransformStream()
                expect(rs.locked).toBe(false)
                expect(ws.locked).toBe(false)
                val tsW = ts.writable.getWriter()
                tsW.write(KNodeBuffer.from("pass"))
                tsW.close()
                val tsR = ts.readable.getReader()
                tsR.read().then { tsPassVal = it.value?.toString() }
                tsR.read().then { tsDone = it.done }
            }
            loop.run()
            expect(tsPassVal).toBe("pass")
            expect(tsDone).toBe(true)
        }

        it("covers async pull errors, tee error propagation, mid-pipe abort, and pending write abort") {
            val loop = KNodeEventLoop()

            // 1. ReadableStream pull() rejecting asynchronously & throwing synchronously
            val pullErrStream = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun pull(
                        enqueue: (KNodeBuffer) -> Unit,
                        close: () -> Unit,
                        error: (Throwable) -> Unit
                    ): KNodePromise<Unit> = KNodePromise.reject(IllegalStateException("async-pull-fail"), loop)
                },
                eventLoop = loop
            )
            var pullErr: Throwable? = null
            loop.withCurrent {
                val r = pullErrStream.getReader()
                r.read().then(onFulfilled = {}, onRejected = { pullErr = it })
                r.closed.catchError { }
            }
            loop.run()
            expect(pullErr).toBeNotNull()

            // 2. tee() source error propagates to both branches
            val teeErrCtl = mutableListOf<(Throwable) -> Unit>()
            val teeErrSrc = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun start(
                        enqueue: (KNodeBuffer) -> Unit,
                        close: () -> Unit,
                        error: (Throwable) -> Unit
                    ): KNodePromise<Unit>? {
                        teeErrCtl.add(error)
                        return null
                    }
                },
                eventLoop = loop
            )
            var b1Err: Throwable? = null
            var b2Err: Throwable? = null
            loop.withCurrent {
                val (b1, b2) = teeErrSrc.tee()
                val r1 = b1.getReader()
                val r2 = b2.getReader()
                r1.closed.catchError { b1Err = it }
                r2.closed.catchError { b2Err = it }
                teeErrCtl[0](IllegalStateException("tee-src-boom"))
            }
            loop.run()
            expect(b1Err).toBeNotNull()
            expect(b2Err).toBeNotNull()

            // 3. pipeTo preventAbort/preventCancel=true + mid-pipe AbortSignal
            val abortMidCtl = KNodeAbortController()
            val midSrc = ReadableStream(eventLoop = loop)
            val midDst = WritableStream(eventLoop = loop)
            var midPipeErr: Throwable? = null
            loop.withCurrent {
                midSrc.pipeTo(midDst, signal = abortMidCtl.signal, preventAbort = true, preventCancel = true)
                    .catchError { midPipeErr = it }
                abortMidCtl.abort(KNodeException("mid-abort", code = "ABORT_ERR"))
            }
            loop.run()
            expect(midPipeErr).toBeNotNull()
            expect(midSrc.locked).toBe(false)
            expect(midDst.locked).toBe(false)

            // 4. WritableStream backpressure (ready transitions pending->resolved) and abort during inFlightWrite
            lateinit var inFlightResolve: () -> Unit
            val bpSink = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit> {
                        val res = KNodePromise.withResolvers<Unit>(loop)
                        inFlightResolve = { res.resolve(Unit) }
                        return res.promise
                    }
                },
                queuingStrategy = CountQueuingStrategy(1),
                eventLoop = loop
            )
            var readyAfterDrain = false
            loop.withCurrent {
                val w = bpSink.getWriter()
                w.closed.catchError { }
                w.write(KNodeBuffer.from("first"))
                w.ready.then { readyAfterDrain = true }
                inFlightResolve()
            }
            loop.run()
            expect(readyAfterDrain).toBe(true)

            lateinit var inFlightResolve2: () -> Unit
            val abortFlightSink = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit> {
                        val res = KNodePromise.withResolvers<Unit>(loop)
                        inFlightResolve2 = { res.resolve(Unit) }
                        return res.promise
                    }
                },
                queuingStrategy = CountQueuingStrategy(1),
                eventLoop = loop
            )
            var abortDuringFlightDone = false
            var queuedWriteErr: Throwable? = null
            loop.withCurrent {
                val w2 = abortFlightSink.getWriter()
                w2.closed.catchError { }
                w2.ready.catchError { }
                w2.write(KNodeBuffer.from("first"))
                w2.write(KNodeBuffer.from("second")).catchError { queuedWriteErr = it }
                w2.abort(IllegalStateException("abort-in-flight")).then { abortDuringFlightDone = true }
                inFlightResolve2()
            }
            loop.run()
            expect(abortDuringFlightDone).toBe(true)
            expect(queuedWriteErr).toBeNotNull()
        }
    }
}
