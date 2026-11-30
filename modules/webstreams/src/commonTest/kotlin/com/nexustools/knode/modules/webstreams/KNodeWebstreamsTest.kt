package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.KNode
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeWebStreamReadResult
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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

    @Test
    fun readableStreamCancelErrorLockingAndByobEdgeCasesWork() {
        val loop = KNodeEventLoop()
        var canceledReason: Throwable? = null
        var pendingReadErr: Throwable? = null
        var releaseReadErr: Throwable? = null
        var emptyViewErr: Throwable? = null
        var bothTeeCanceled = false

        loop.withCurrent {
            val cancelable = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit> {
                        canceledReason = reason
                        return KNodePromise.resolve(Unit, loop)
                    }
                },
                eventLoop = loop
            )
            val reader = cancelable.getReader()
            assertFailsWith<KNodeException> { cancelable.getReader() }
            assertFailsWith<KNodeException> { cancelable.getBYOBReader() }
            cancelable.cancel(IllegalStateException("locked")).catchError { /* locked cancel rejected */ }
            reader.cancel(IllegalArgumentException("stop-now"))

            // Pending read rejected when stream errors, desiredSize becomes null
            val errStream = ReadableStream(eventLoop = loop)
            assertEquals(1, errStream.desiredSize)
            val errReader = errStream.getReader()
            errReader.read().catchError { pendingReadErr = it; KNodeWebStreamReadResult(null, true) }
            errStream.error(KNodeException("boom", code = "ERR_TEST"))
            assertNull(errStream.desiredSize)

            // Releasing lock fails pending reads and allows re-locking
            val relStream = ReadableStream(eventLoop = loop)
            val rRel = relStream.getReader()
            rRel.read().catchError { releaseReadErr = it; KNodeWebStreamReadResult(null, true) }
            rRel.releaseLock()
            rRel.read().catchError { KNodeWebStreamReadResult(null, true) }
            val byob = relStream.getBYOBReader()
            byob.read(KNodeBuffer.alloc(0)).catchError { emptyViewErr = it; KNodeWebStreamReadResult(null, true) }
            byob.releaseLock()

            // Tee cancellation propagates when both branches cancel
            var sourceCanceled = false
            val teeSrc = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit> {
                        sourceCanceled = true
                        return KNodePromise.resolve(Unit, loop)
                    }
                },
                eventLoop = loop
            )
            val (t1, t2) = teeSrc.tee()
            t1.cancel(KNodeException("c1"))
            t2.cancel(KNodeException("c2")).then {
                bothTeeCanceled = sourceCanceled
            }
        }
        loop.run()

        assertEquals("stop-now", canceledReason?.message)
        assertEquals("boom", pendingReadErr?.message)
        assertNotNull(releaseReadErr)
        assertNotNull(emptyViewErr)
        assertTrue(bothTeeCanceled)
    }

    @Test
    fun pipeToRespectsPreventFlagsAndAbortSignal() {
        val loop = KNodeEventLoop()
        var destClosedWithPrevent = false
        var abortedErr: Throwable? = null
        var preventCancelCalled = false
        var preventAbortCalled = false

        loop.withCurrent {
            // preventClose keeps destination writable after source ends
            val src1 = ReadableStream(eventLoop = loop)
            src1.enqueue(KNodeBuffer.from("part1"))
            src1.close()
            val sink1 = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun close(): KNodePromise<Unit>? {
                        destClosedWithPrevent = true
                        return null
                    }
                },
                eventLoop = loop
            )
            src1.pipeTo(sink1, preventClose = true).then {
                val w = sink1.getWriter()
                w.write(KNodeBuffer.from("part2")).then { w.close() }
            }

            // AbortSignal already aborted triggers shutdown honoring preventAbort/preventCancel
            val ctrl = KNodeAbortController()
            ctrl.abort(KNodeException("pre-aborted", code = "ABORT_ERR"))
            val src2 = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit> {
                        preventCancelCalled = true
                        return KNodePromise.resolve(Unit, loop)
                    }
                },
                eventLoop = loop
            )
            val sink2 = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun abort(reason: Throwable?): KNodePromise<Unit>? {
                        preventAbortCalled = true
                        return null
                    }
                },
                eventLoop = loop
            )
            src2.pipeTo(sink2, signal = ctrl.signal, preventAbort = true, preventCancel = true)
                .catchError { abortedErr = it }
        }
        loop.run()

        assertTrue(destClosedWithPrevent) // closed manually after preventClose allowed writing part2
        assertEquals("pre-aborted", abortedErr?.message)
        assertFalse(preventCancelCalled)
        assertFalse(preventAbortCalled)
    }

    @Test
    fun writableStreamBackpressureAbortAndTransformErrorPropagationWork() {
        val loop = KNodeEventLoop()
        var sinkAbortedReason: Throwable? = null
        var writeAfterCloseErr: Throwable? = null
        var transformErrSeen: Throwable? = null
        var readyAfterDrain = false

        loop.withCurrent {
            // Backpressure & ready transition
            val pendingWrite = KNodePromise.withResolvers<Unit>(loop)
            val ws = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit> = pendingWrite.promise
                },
                queuingStrategy = ByteLengthQueuingStrategy(4),
                eventLoop = loop
            )
            val writer = ws.getWriter()
            assertEquals(4, writer.desiredSize)
            val w1 = writer.write(KNodeBuffer.from("12345")) // exceeds HWM=4 -> desiredSize < 0
            assertTrue((writer.desiredSize ?: 0) < 0)
            pendingWrite.resolve(Unit)
            w1.then {
                writer.ready.then {
                    readyAfterDrain = true
                    writer.close().then {
                        writer.write(KNodeBuffer.from("x")).catchError { writeAfterCloseErr = it }
                    }
                }
            }

            // Abort sink
            val abortWs = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun abort(reason: Throwable?): KNodePromise<Unit>? {
                        sinkAbortedReason = reason
                        return null
                    }
                },
                eventLoop = loop
            )
            abortWs.abort(KNodeException("abort-ws"))

            // Transform error propagation
            val failingTransform = TransformStream(
                transformer = object : KNodeWebTransformer {
                    override fun transform(chunk: KNodeBuffer, enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        throw KNodeException("xform-fail")
                    }
                },
                eventLoop = loop
            )
            val tw = failingTransform.writable.getWriter()
            val tr = failingTransform.readable.getReader()
            tw.write(KNodeBuffer.from("bad")).catchError { /* rejected write */ }
            tr.read().catchError { transformErrSeen = it; KNodeWebStreamReadResult(null, true) }
        }
        loop.run()

        assertTrue(readyAfterDrain)
        assertNotNull(writeAfterCloseErr)
        assertEquals("abort-ws", sinkAbortedReason?.message)
        assertEquals("xform-fail", transformErrSeen?.message)

        // KNodeWebstreams module facade factory methods
        val bqs = KNodeWebstreams.createByteLengthQueuingStrategy(16)
        val cqs = KNodeWebstreams.createCountQueuingStrategy(4)
        assertEquals(16, bqs.highWaterMark)
        assertEquals(3, bqs.size(KNodeBuffer.from("abc")))
        assertEquals(4, cqs.highWaterMark)
        assertEquals(1, cqs.size(KNodeBuffer.from("abcdef")))
        assertFailsWith<KNodeException> { ByteLengthQueuingStrategy(-1) }
        assertFailsWith<KNodeException> { CountQueuingStrategy(-1) }

        val rs = KNodeWebstreams.createReadableStream()
        val ws = KNodeWebstreams.createWritableStream()
        val ts = KNodeWebstreams.createTransformStream()
        assertFalse(rs.locked)
        assertFalse(ws.locked)
        assertFalse(ts.readable.locked)
    }

    @Test
    fun byobReaderPendingReadsPartialFillCancelReleaseAndClosedErroredStates() {
        val loop = KNodeEventLoop()
        var byobEmptyErr: Throwable? = null
        var byobReleasedReadErr: Throwable? = null
        var byobReleasedCancelErr: Throwable? = null
        var byobPendingReleasedErr: Throwable? = null
        var byobClosedPromiseResolved = false
        var byobClosedErr: Throwable? = null
        var partialResult: KNodeWebStreamReadResult? = null
        var remainderResult: KNodeWebStreamReadResult? = null
        var eofResult: KNodeWebStreamReadResult? = null
        var cancelReasonSeen: Throwable? = null

        loop.withCurrent {
            // 1. Pending BYOB read woken directly by enqueue(), including partial fill + remainder queued
            val rs1 = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit>? {
                        cancelReasonSeen = reason
                        return null
                    }
                },
                eventLoop = loop
            )
            val byob1 = rs1.getBYOBReader()
            val pendingView = KNodeBuffer.alloc(3)
            byob1.read(pendingView).then { res ->
                partialResult = res
                Unit
            }
            // Empty view fails immediately
            byob1.read(KNodeBuffer.alloc(0)).catchError {
                byobEmptyErr = it
                KNodeWebStreamReadResult(null, true)
            }

            // Enqueue 5 bytes: first 3 satisfy pending BYOB read, remaining 2 buffered
            rs1.enqueue(KNodeBuffer.from("hello"))
            val nextView = KNodeBuffer.alloc(4)
            byob1.read(nextView).then { res ->
                remainderResult = res
                Unit
            }
            rs1.close()
            byob1.read(KNodeBuffer.alloc(2)).then { res ->
                eofResult = res
                Unit
            }
            byob1.closed.then {
                byobClosedPromiseResolved = true
                Unit
            }

            // Release lock (and idempotent second release) -> post-release calls fail
            byob1.releaseLock()
            byob1.releaseLock()
            byob1.read(KNodeBuffer.alloc(2)).catchError {
                byobReleasedReadErr = it
                KNodeWebStreamReadResult(null, true)
            }
            byob1.cancel(KNodeException("late")).catchError { byobReleasedCancelErr = it }

            // 2. Pending BYOB read interrupted by releaseLock()
            val rs2 = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit>? {
                        cancelReasonSeen = reason
                        return null
                    }
                },
                eventLoop = loop
            )
            val byob2 = rs2.getBYOBReader()
            byob2.read(KNodeBuffer.alloc(4)).catchError {
                byobPendingReleasedErr = it
                KNodeWebStreamReadResult(null, true)
            }
            byob2.closed.catchError { byobClosedErr = it }
            byob2.releaseLock()

            // 3. Cancel via active BYOB reader invokes underlyingSource.cancel and closes reader
            val rs3 = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit>? {
                        cancelReasonSeen = reason
                        return null
                    }
                },
                eventLoop = loop
            )
            val byob3 = rs3.getBYOBReader()
            byob3.cancel(KNodeException("byob-cancel"))

            // 4. Default reader closed / cancel-after-release / errored stream read & attach
            val defReleased = ReadableStream(eventLoop = loop).getReader()
            defReleased.closed
            defReleased.releaseLock()
            defReleased.releaseLock()
            var defCancelReleasedErr: Throwable? = null
            defReleased.cancel().catchError { defCancelReleasedErr = it }

            val errSource = ReadableStream(eventLoop = loop)
            val boom = KNodeException("src-err")
            errSource.error(boom)
            var readFromErroredErr: Throwable? = null
            errSource.getReader().read().catchError {
                readFromErroredErr = it
                KNodeWebStreamReadResult(null, true)
            }
            val byobErrored = ReadableStream(eventLoop = loop)
            val byobReaderErr = byobErrored.getBYOBReader()
            var byobPendingErroredErr: Throwable? = null
            byobReaderErr.read(KNodeBuffer.alloc(4)).catchError {
                byobPendingErroredErr = it
                KNodeWebStreamReadResult(null, true)
            }
            byobErrored.error(boom)

            loop.run()
            assertNotNull(defCancelReleasedErr)
            assertSame(boom, readFromErroredErr)
            assertSame(boom, byobPendingErroredErr)
        }

        assertNotNull(byobEmptyErr)
        assertNotNull(byobReleasedReadErr)
        assertNotNull(byobReleasedCancelErr)
        assertNotNull(byobPendingReleasedErr)
        assertNotNull(byobClosedErr)
        assertTrue(byobClosedPromiseResolved)
        assertEquals("hel", partialResult?.value?.toString())
        assertFalse(partialResult?.done ?: true)
        assertEquals("lo", remainderResult?.value?.toString())
        assertTrue(eofResult?.done ?: false)
        assertEquals("byob-cancel", cancelReasonSeen?.message)
    }

    @Test
    fun pipeToOptionsErrorsAbortSignalAndTeeErrorBranches() {
        val loop = KNodeEventLoop()
        var lockedSrcErr: Throwable? = null
        var lockedDstErr: Throwable? = null
        var signalAbortErr: Throwable? = null
        var writeFailPipeErr: Throwable? = null
        var readFailPipeErr: Throwable? = null
        var teeBranch1Err: Throwable? = null
        var teeBranch2Err: Throwable? = null
        var destClosedWithPreventClose = true
        var sourceCanceledOnAbort = false

        loop.withCurrent {
            // Locked source / locked destination rejections
            val lockedSrc = ReadableStream(eventLoop = loop)
            lockedSrc.getReader()
            lockedSrc.pipeTo(WritableStream(eventLoop = loop)).catchError { lockedSrcErr = it }

            val lockedDst = WritableStream(eventLoop = loop)
            lockedDst.getWriter()
            ReadableStream(eventLoop = loop).pipeTo(lockedDst).catchError { lockedDstErr = it }

            // pipeTo with preventClose = true
            val keepOpenDest = WritableStream(eventLoop = loop)
            val srcOpen = ReadableStream(eventLoop = loop)
            srcOpen.enqueue(KNodeBuffer.from("x"))
            srcOpen.close()
            srcOpen.pipeTo(destination = keepOpenDest, preventClose = true).then {
                destClosedWithPreventClose = (keepOpenDest.desiredSize == null)
                Unit
            }

            // pipeTo live AbortSignal abort + preventCancel = true
            val ctrl = KNodeAbortController()
            val slowSrc = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit>? {
                        sourceCanceledOnAbort = true
                        return null
                    }
                },
                eventLoop = loop
            )
            slowSrc.pipeTo(
                destination = WritableStream(eventLoop = loop),
                signal = ctrl.signal,
                preventAbort = false,
                preventCancel = true
            ).catchError { signalAbortErr = it }
            ctrl.abort(KNodeException("abort-live"))

            // pipeTo sink write rejection propagates to pipeTo and cancels source
            var srcCanceledByWriteErr = false
            val okSrc = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun cancel(reason: Throwable?): KNodePromise<Unit>? {
                        srcCanceledByWriteErr = true
                        return null
                    }
                },
                eventLoop = loop
            )
            okSrc.enqueue(KNodeBuffer.from("trigger"))
            val badSink = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit> =
                        KNodePromise.reject(KNodeException("sink-write-fail"), loop)
                },
                eventLoop = loop
            )
            okSrc.pipeTo(badSink).catchError { writeFailPipeErr = it }

            // pipeTo source pull throw fails read -> aborts writable
            val throwingSrc = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? {
                        throw KNodeException("pull-boom")
                    }
                },
                eventLoop = loop
            )
            throwingSrc.pipeTo(WritableStream(eventLoop = loop)).catchError { readFailPipeErr = it }

            // tee() error propagation to both branches
            val errTeeSrc = ReadableStream(eventLoop = loop)
            val (tb1, tb2) = errTeeSrc.tee()
            tb1.getReader().read().catchError {
                teeBranch1Err = it
                KNodeWebStreamReadResult(null, true)
            }
            tb2.getReader().read().catchError {
                teeBranch2Err = it
                KNodeWebStreamReadResult(null, true)
            }
            errTeeSrc.error(KNodeException("tee-err"))

            loop.run()
            assertTrue(srcCanceledByWriteErr)
        }

        assertNotNull(lockedSrcErr)
        assertNotNull(lockedDstErr)
        assertFalse(destClosedWithPreventClose)
        assertFalse(sourceCanceledOnAbort)
        assertEquals("abort-live", signalAbortErr?.message)
        assertEquals("sink-write-fail", writeFailPipeErr?.message)
        assertEquals("pull-boom", readFailPipeErr?.message)
        assertEquals("tee-err", teeBranch1Err?.message)
        assertEquals("tee-err", teeBranch2Err?.message)
    }

    @Test
    fun readableAsyncStartPullCancelErrorsWritableAndTransformAsyncEdges() {
        val loop = KNodeEventLoop()
        var asyncStartPullRan = false
        var asyncFinalDesiredSize: Int? = null
        var startThrowErr: Throwable? = null
        var pullAsyncRejectErr: Throwable? = null
        var wsStartThrowErr: Throwable? = null
        var wsStartRejectErr: Throwable? = null
        var wsCloseThrowErr: Throwable? = null
        var wsAbortAsyncReason: Throwable? = null
        var wsReleasedWriteErr: Throwable? = null
        var wsReleasedCloseErr: Throwable? = null
        var wsReleasedAbortErr: Throwable? = null
        var passthroughOut = ""
        var tsStartErr: Throwable? = null
        var tsFlushErr: Throwable? = null
        var tsReadableCancelErr: Throwable? = null

        loop.withCurrent {
            // Readable async start resolving then pull returning async promise
            val asyncRs = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun start(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit> {
                        val res = KNodePromise.withResolvers<Unit>(loop)
                        loop.enqueuePendingCallback { res.resolve(Unit) }
                        return res.promise
                    }

                    override fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit> {
                        asyncStartPullRan = true
                        val res = KNodePromise.withResolvers<Unit>(loop)
                        loop.enqueuePendingCallback {
                            enqueue(KNodeBuffer.from("async"))
                            close()
                            res.resolve(Unit)
                        }
                        return res.promise
                    }
                },
                eventLoop = loop
            )
            assertEquals(1, asyncRs.desiredSize)
            val asyncReader = asyncRs.getReader()
            asyncReader.read().then {
                asyncFinalDesiredSize = asyncRs.desiredSize
                Unit
            }

            // Readable start sync throw -> errored
            val startThrowRs = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun start(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit>? {
                        throw KNodeException("rs-start-throw")
                    }
                },
                eventLoop = loop
            )
            startThrowRs.getReader().read().catchError {
                startThrowErr = it
                KNodeWebStreamReadResult(null, true)
            }

            // Readable pull async rejection -> errored
            val pullRejectRs = ReadableStream(
                underlyingSource = object : KNodeWebReadableSource {
                    override fun pull(enqueue: (KNodeBuffer) -> Unit, close: () -> Unit, error: (Throwable) -> Unit): KNodePromise<Unit> =
                        KNodePromise.reject(KNodeException("rs-pull-reject"), loop)
                },
                eventLoop = loop
            )
            pullRejectRs.getReader().read().catchError {
                pullAsyncRejectErr = it
                KNodeWebStreamReadResult(null, true)
            }

            // Writable start sync throw & async reject
            val wsThrow = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun start(): KNodePromise<Unit>? {
                        throw KNodeException("ws-start-throw")
                    }
                },
                eventLoop = loop
            )
            assertNull(wsThrow.desiredSize)
            wsThrow.getWriter().write(KNodeBuffer.from("a")).catchError { wsStartThrowErr = it }

            val wsReject = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun start(): KNodePromise<Unit> =
                        KNodePromise.reject(KNodeException("ws-start-reject"), loop)
                },
                eventLoop = loop
            )
            wsReject.getWriter().closed.catchError { wsStartRejectErr = it }

            // Writable close sync throw & abort during in-flight write & released writer guards
            val wsCloseThrow = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun close(): KNodePromise<Unit>? {
                        throw KNodeException("ws-close-throw")
                    }
                },
                eventLoop = loop
            )
            wsCloseThrow.close().catchError { wsCloseThrowErr = it }

            val inFlightResolvers = KNodePromise.withResolvers<Unit>(loop)
            val wsInFlight = WritableStream(
                underlyingSink = object : KNodeWebWritableSink {
                    override fun write(chunk: KNodeBuffer): KNodePromise<Unit> =
                        inFlightResolvers.promise

                    override fun abort(reason: Throwable?): KNodePromise<Unit> {
                        wsAbortAsyncReason = reason
                        return KNodePromise.resolve(Unit, loop)
                    }
                },
                eventLoop = loop
            )
            val wInFlight = wsInFlight.getWriter()
            wInFlight.write(KNodeBuffer.from("pending")).catchError { /* expected abort rejection */ }
            wsInFlight.abort(KNodeException("in-flight-abort")).catchError { /* locked reject */ }
            wInFlight.abort(KNodeException("in-flight-abort")).catchError { /* handle gracefully */ }
            inFlightResolvers.resolve(Unit)

            val wsRel = WritableStream(eventLoop = loop)
            val relW = wsRel.getWriter()
            relW.releaseLock()
            relW.releaseLock()
            relW.write(KNodeBuffer.from("x")).catchError { wsReleasedWriteErr = it }
            relW.close().catchError { wsReleasedCloseErr = it }
            relW.abort().catchError { wsReleasedAbortErr = it }

            // TransformStream null transformer passthrough
            val passTs = TransformStream(transformer = null, eventLoop = loop)
            val pw = passTs.writable.getWriter()
            val pr = passTs.readable.getReader()
            pw.write(KNodeBuffer.from("pass"))
            pw.close()
            pr.read().then { res ->
                passthroughOut = res.value?.toString() ?: ""
                Unit
            }

            // TransformStream start throw & async flush throw & readable cancel erroring writable
            val badStartTs = TransformStream(
                transformer = object : KNodeWebTransformer {
                    override fun start(enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        throw KNodeException("ts-start-throw")
                    }
                },
                eventLoop = loop
            )
            badStartTs.readable.getReader().read().catchError {
                tsStartErr = it
                KNodeWebStreamReadResult(null, true)
            }

            val badFlushTs = TransformStream(
                transformer = object : KNodeWebTransformer {
                    override fun flush(enqueue: (KNodeBuffer) -> Unit): KNodePromise<Unit>? {
                        throw KNodeException("ts-flush-throw")
                    }
                },
                eventLoop = loop
            )
            badFlushTs.writable.close().catchError { tsFlushErr = it }

            val cancelTs = TransformStream(eventLoop = loop)
            cancelTs.readable.cancel(KNodeException("ts-cancel"))
            cancelTs.writable.getWriter().write(KNodeBuffer.from("x")).catchError { tsReadableCancelErr = it }

            loop.run()
        }

        assertTrue(asyncStartPullRan)
        assertEquals(0, asyncFinalDesiredSize)
        assertEquals("rs-start-throw", startThrowErr?.message)
        assertEquals("rs-pull-reject", pullAsyncRejectErr?.message)
        assertEquals("ws-start-throw", wsStartThrowErr?.message)
        assertEquals("ws-start-reject", wsStartRejectErr?.message)
        assertEquals("ws-close-throw", wsCloseThrowErr?.message)
        assertEquals("in-flight-abort", wsAbortAsyncReason?.message)
        assertNotNull(wsReleasedWriteErr)
        assertNotNull(wsReleasedCloseErr)
        assertNotNull(wsReleasedAbortErr)
        assertEquals("pass", passthroughOut)
        assertEquals("ts-start-throw", tsStartErr?.message)
        assertEquals("ts-flush-throw", tsFlushErr?.message)
        assertEquals("ts-cancel", tsReadableCancelErr?.message)
    }
}
