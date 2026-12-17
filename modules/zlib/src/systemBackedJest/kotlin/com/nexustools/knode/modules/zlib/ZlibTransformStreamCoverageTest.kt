package com.nexustools.knode.modules.zlib

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

private class ZlibTestSink(
    private val throwOnWrite: Boolean = false
) : KNodeEventEmitter(), KNodeWritable {
    val chunks = mutableListOf<KNodeBuffer>()
    var disposedFlag = false
    var finishedFlag = false
    var writtenCount = 0L

    override var highWaterMark: Int = 1024
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isWritable: Boolean get() = !disposedFlag && !finishedFlag
    override val isFinished: Boolean get() = finishedFlag
    override val bytesWritten: Long get() = writtenCount
    override val isDisposed: Boolean get() = disposedFlag

    override fun write(buffer: KNodeBuffer): Boolean {
        if (throwOnWrite) {
            throw KNodeException("sink write failed", code = "ERR_SINK_WRITE")
        }
        chunks.add(buffer)
        writtenCount += buffer.length.toLong()
        return true
    }

    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (finalBuffer != null && finalBuffer.length > 0) write(finalBuffer)
        finishedFlag = true
        emit("finish")
        return KNodePromise.resolve(Unit)
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable = subscribe("drain", KNodeEventListener { listener() })
    override fun onFinish(listener: () -> Unit): KNodeDisposable = subscribe("finish", KNodeEventListener { listener() })
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        subscribe("error", KNodeEventListener { args -> (args.firstOrNull() as? Throwable)?.let(listener) })
    override fun onClose(listener: () -> Unit): KNodeDisposable = subscribe("close", KNodeEventListener { listener() })
    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }
    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            finishedFlag = true
            emit("close")
        }
    }
}

@JestSuite("ZlibTransformStreamCoverage")
val zlibTransformStreamCoverageSuite = jestSuite("ZlibTransformStreamCoverage") {
    describe("ZlibTransformStreamCoverage") {
        it("backpressureDrainPauseResumeUnshiftReadAllPipeAndFailPathsWork") {
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. Secondary asyncProcessor constructor, write(text, encoding), highWaterMark + nextTick drain + unshift/read/pause/resume
                val asyncStream = ZlibTransformStream(
                    asyncProcessor = { buf -> KNodePromise.resolve(buf) },
                    initialHighWaterMark = 4
                )
                expect(asyncStream.highWaterMark).toBe(4)
                expect(asyncStream.isReadable).toBe(true)
                expect(asyncStream.isWritable).toBe(true)
                expect(asyncStream.isPaused).toBe(false)
                expect(asyncStream.isEnded).toBe(false)
                expect(asyncStream.isFinished).toBe(false)
                expect(asyncStream.bytesRead).toBe(0L)
                expect(asyncStream.bytesWritten).toBe(0L)

                var drainCount = 0
                var pauseCount = 0
                var resumeCount = 0
                var finishCount = 0
                var endCount = 0
                asyncStream.onDrain { drainCount++ }
                asyncStream.subscribe("pause", KNodeEventListener { pauseCount++ })
                asyncStream.subscribe("resume", KNodeEventListener { resumeCount++ })
                asyncStream.onFinish { finishCount++ }
                asyncStream.onEnd { endCount++ }

                asyncStream.pause()
                expect(asyncStream.isPaused).toBe(true)
                expect(asyncStream.write("ab", KNodeBufferEncoding.UTF8)).toBe(true)
                // Triggers highWaterMark backpressure (length 2+4 >= 4) and schedules nextTick drain
                expect(asyncStream.write("cdef", KNodeBufferEncoding.UTF8)).toBe(false)

                loop.withCurrent {
                    asyncStream.flush().thenCompose {
                        // Empty flush after prior flush finishes
                        asyncStream.flush()
                    }.thenCompose {
                        // Already flushed + !stateful + empty end() hits fast completion path
                        asyncStream.end()
                    }
                }
                loop.run()
                expect(pauseCount).toBe(1)
                expect(drainCount >= 1).toBe(true)
                expect(finishCount).toBe(1)
                expect(endCount).toBe(1)
                expect(asyncStream.bytesWritten).toBe(6L)
                expect(asyncStream.bytesRead).toBe(6L)

                // Read queued items, unshift empty (no-op) + non-empty, and drain via onData after resume
                asyncStream.unshift(KNodeBuffer.EMPTY)
                val firstRead = asyncStream.read(10).let { p ->
                    var v: KNodeBuffer? = null
                    loop.withCurrent { p.then { v = it } }
                    loop.run()
                    v
                }
                expect(firstRead?.toString()).toBe("abcdef")
                asyncStream.unshift(KNodeBuffer.from("restored"))
                val drainedViaResume = mutableListOf<String>()
                // While paused, onData leaves queue intact; resume delivers queued item
                asyncStream.onData { drainedViaResume.add(it.toString()) }
                expect(drainedViaResume.isEmpty()).toBe(true)
                asyncStream.resume()
                expect(resumeCount).toBe(1)
                expect(drainedViaResume).toEqual(listOf("restored"))

                // 2. Concurrent overlapping flush() calls and rejected priorFlush before end()
                var step = 0
                val chained = ZlibTransformStream({ raw, _ ->
                    step++
                    if (step == 1) {
                        KNodePromise.reject(KNodeException("first-flush-err", code = "ERR_FIRST"))
                    } else {
                        KNodePromise.resolve(KNodeBuffer.wrap(raw))
                    }
                })
                var chainedEndErr: Throwable? = null
                loop.withCurrent {
                    chained.write(KNodeBuffer.from("one"))
                    val f1 = chained.flush()
                    f1.catchError { }
                    chained.write(KNodeBuffer.from("two"))
                    val f2 = chained.flush()
                    f2.catchError { }
                    // Trigger empty flush while f2 is still pending
                    chained.flush().catchError { }
                    chained.end(KNodeBuffer.from("three")).catchError { chainedEndErr = it }
                }
                loop.run()
                // Second flush succeeded so chained.end succeeded; test direct rejected priorFlush before end
                expect(chainedEndErr).toBeNull()

                val failFirstThenEnd = ZlibTransformStream({ _, _ ->
                    KNodePromise.reject(KNodeException("prior-failed", code = "ERR_PRIOR"))
                })
                var priorEndErr: Throwable? = null
                loop.withCurrent {
                    failFirstThenEnd.write(KNodeBuffer.from("x"))
                    failFirstThenEnd.flush().catchError { }
                    failFirstThenEnd.end().catchError { priorEndErr = it }
                }
                loop.run()
                expect((priorEndErr as? KNodeException)?.code).toBe("ERR_PRIOR")

                // 3. readAll() + premature dispose -> ERR_STREAM_PREMATURE_CLOSE
                val prematureStream = ZlibTransformStream({ KNodePromise.resolve(it) })
                var prematureReadErr: Throwable? = null
                var prematurePipeErr: Throwable? = null
                loop.withCurrent {
                    prematureStream.readAll().catchError {
                        prematureReadErr = it
                        KNodeBuffer.EMPTY
                    }
                    prematureStream.pipe(ZlibTestSink()).catchError {
                        prematurePipeErr = it
                        -1L
                    }
                    prematureStream.dispose()
                }
                loop.run()
                expect((prematureReadErr as? KNodeException)?.code).toBe("ERR_STREAM_PREMATURE_CLOSE")
                expect((prematurePipeErr as? KNodeException)?.code).toBe("ERR_STREAM_PREMATURE_CLOSE")

                // Calling readAll() / pipe() AFTER premature dispose hits immediate rejection guards
                var postDisposeReadErr: Throwable? = null
                var postDisposePipeErr: Throwable? = null
                loop.withCurrent {
                    prematureStream.readAll().catchError {
                        postDisposeReadErr = it
                        KNodeBuffer.EMPTY
                    }
                    prematureStream.pipe(ZlibTestSink()).catchError {
                        postDisposePipeErr = it
                        -1L
                    }
                }
                loop.run()
                expect((postDisposeReadErr as? KNodeException)?.code).toBe("ERR_STREAM_PREMATURE_CLOSE")
                expect((postDisposePipeErr as? KNodeException)?.code).toBe("ERR_STREAM_PREMATURE_CLOSE")

                // 4. pipe() when destination.write() throws during onData -> failPipe + sink onError -> failPipe
                val errWritePipeSrc = ZlibTransformStream({ KNodePromise.resolve(it) })
                val throwSink = ZlibTestSink(throwOnWrite = true)
                var sinkWritePipeErr: Throwable? = null
                loop.withCurrent {
                    errWritePipeSrc.pipe(throwSink).catchError {
                        sinkWritePipeErr = it
                        -1L
                    }
                    errWritePipeSrc.write(KNodeBuffer.from("boom"))
                    errWritePipeSrc.flush()
                }
                loop.run()
                expect((sinkWritePipeErr as? KNodeException)?.code).toBe("ERR_SINK_WRITE")

                // Destination error event cancels pipe cleanly
                val dstErrPipeSrc = ZlibTransformStream({ KNodePromise.resolve(it) })
                val errSink = ZlibTestSink()
                var dstEmitPipeErr: Throwable? = null
                loop.withCurrent {
                    dstErrPipeSrc.pipe(errSink).catchError {
                        dstEmitPipeErr = it
                        -1L
                    }
                    errSink.emit("error", KNodeException("sink-event-err", code = "ERR_SINK_EVT"))
                }
                loop.run()
                expect((dstEmitPipeErr as? KNodeException)?.code).toBe("ERR_SINK_EVT")

                // 5. fail(err) emits error & close once and second fail() is idempotent
                var closeDispCount = 0
                var failErrCount = 0
                val failTarget = ZlibTransformStream({ KNodePromise.resolve(it) }, onDispose = { closeDispCount++ })
                failTarget.onError { failErrCount++ }
                failTarget.onClose { }
                failTarget.fail(KNodeException("forced", code = "ERR_FORCED"))
                failTarget.fail(KNodeException("second", code = "ERR_SECOND"))
                expect(failErrCount).toBe(1)
                expect(closeDispCount).toBe(1)
                expect(failTarget.isDisposed).toBe(true)

                // 6. pipe() after stream already ended flushes queued output
                val preEnded = ZlibTransformStream({ KNodePromise.resolve(it) })
                preEnded.pause()
                loop.withCurrent { preEnded.end(KNodeBuffer.from("queued-before-pipe")) }
                loop.run()
                val lateSink = ZlibTestSink()
                var latePiped = -1L
                loop.withCurrent {
                    preEnded.pipe(lateSink, endDestination = true).then { latePiped = it }
                }
                loop.run()
                expect(latePiped).toBe("queued-before-pipe".length.toLong())
                expect(lateSink.finishedFlag).toBe(true)
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }

        it("coversStatefulTransformAsyncFlushEndReadAllPipeAndDisposalBranches") {
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. stateful = true transform / flushTransform (empty, non-empty, empty-output, disposed)
                val stateful = ZlibTransformStream(
                    chunkProcessor = { bytes, finish ->
                        when {
                            bytes.contentEquals("skip".encodeToByteArray()) -> KNodePromise.resolve(KNodeBuffer.EMPTY)
                            finish -> KNodePromise.resolve(KNodeBuffer.from("done"))
                            else -> KNodePromise.resolve(KNodeBuffer.wrap(bytes))
                        }
                    },
                    stateful = true
                )
                var tEmpty: KNodeBuffer? = KNodeBuffer.from("x")
                var tSkip: KNodeBuffer? = KNodeBuffer.from("x")
                var tVal: KNodeBuffer? = null
                var fEmptyOut: KNodeBuffer? = KNodeBuffer.from("x")
                loop.withCurrent {
                    stateful.transform(KNodeBuffer.EMPTY).then { tEmpty = it }
                    stateful.transform(KNodeBuffer.from("skip")).then { tSkip = it }
                    stateful.transform(KNodeBuffer.from("ok")).then { tVal = it }
                    stateful.flushTransform().then { fEmptyOut = it }
                }
                loop.run()
                expect(tEmpty).toBeNull()
                expect(tSkip).toBeNull()
                expect(tVal?.toString()).toBe("ok")
                expect(fEmptyOut?.toString()).toBe("done")

                val emptyFlushTransform = ZlibTransformStream({ _, _ -> KNodePromise.resolve(KNodeBuffer.EMPTY) }, stateful = true)
                var emptyFT: KNodeBuffer? = KNodeBuffer.from("x")
                loop.withCurrent { emptyFlushTransform.flushTransform().then { emptyFT = it } }
                loop.run()
                expect(emptyFT).toBeNull()
                emptyFlushTransform.dispose()
                var ftDisposedCode: String? = null
                try {
                    emptyFlushTransform.flushTransform()
                } catch (err: KNodeException) {
                    ftDisposedCode = err.code
                }
                expect(ftDisposedCode).toBe("ERR_STREAM_DESTROYED")

                // 2. Duplicate backpressure writes (drainScheduled == true) & dispose before nextTick drain fires
                val drainCancel = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) }, initialHighWaterMark = 2)
                drainCancel.byteOrder = KNodeByteOrder.BIG_ENDIAN
                expect(drainCancel.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)
                var unexpectedDrain = 0
                drainCancel.onDrain { unexpectedDrain++ }
                loop.withCurrent {
                    expect(drainCancel.write(KNodeBuffer.EMPTY)).toBe(true)
                    expect(drainCancel.write(KNodeBuffer.from("abc"))).toBe(false)
                    // Second >= HWM write hits drainScheduled == true branch
                    expect(drainCancel.write(KNodeBuffer.from("def"))).toBe(false)
                    // Disposing before nextTick cancels drain emission cleanly
                    drainCancel.close()
                }
                loop.run()
                expect(unexpectedDrain).toBe(0)
                var writeAfterDisposeCode: String? = null
                try {
                    drainCancel.write(KNodeBuffer.from("x"))
                } catch (err: KNodeException) {
                    writeAfterDisposeCode = err.code
                }
                expect(writeAfterDisposeCode).toBe("ERR_STREAM_WRITE_AFTER_END")
                var flushAfterDisposeCode: String? = null
                loop.withCurrent {
                    drainCancel.flush().catchError { err ->
                        flushAfterDisposeCode = (err as? KNodeException)?.code
                    }
                }
                loop.run()
                expect(flushAfterDisposeCode).toBe("ERR_STREAM_DESTROYED")
                var endAfterDisposeCode: String? = null
                try {
                    drainCancel.end()
                } catch (err: KNodeException) {
                    endAfterDisposeCode = err.code
                }
                expect(endAfterDisposeCode).toBe("ERR_STREAM_DESTROYED")

                // 3. Truly pending async priorFlush: onFulfilled -> flush #2 & end(), onRejected -> flush #2, plus end() empty output
                val gate1 = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val gate2 = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val gate3 = KNodePromise.withResolvers<KNodeBuffer>(loop)
                var seq = 0
                val queuedEvents = mutableListOf<String>()
                val asyncOrder = ZlibTransformStream({ _, finish ->
                    seq++
                    when (seq) {
                        1 -> gate1.promise
                        2 -> gate2.promise
                        else -> if (finish) gate3.promise else KNodePromise.resolve(KNodeBuffer.EMPTY)
                    }
                }, stateful = false)
                asyncOrder.onData { queuedEvents.add("data:${it.toString()}") }
                var chainedEndDone = false
                loop.withCurrent {
                    asyncOrder.write(KNodeBuffer.from("1"))
                    val f1 = asyncOrder.flush()
                    // Pending empty flush returns priorFlush
                    expect(asyncOrder.flush() === f1).toBe(true)
                    asyncOrder.write(KNodeBuffer.from("2"))
                    asyncOrder.flush() // attaches to gate1.onFulfilled
                    asyncOrder.end(KNodeBuffer.from("3")).then { chainedEndDone = true } // attaches to gate2.onFulfilled
                    gate1.resolve(KNodeBuffer.EMPTY) // empty flush output
                    gate2.resolve(KNodeBuffer.from("mid"))
                    gate3.resolve(KNodeBuffer.EMPTY) // empty end output
                }
                loop.run()
                expect(chainedEndDone).toBe(true)
                expect(queuedEvents).toEqual(listOf("data:mid"))

                // priorFlush rejects -> second flush still runs via onRejected; next end fails if its priorFlush rejects
                val failGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                var failStep = 0
                val rejectPrior = ZlibTransformStream({ b, _ ->
                    failStep++
                    if (failStep == 1) failGate.promise else KNodePromise.resolve(KNodeBuffer.wrap(b))
                })
                var recoveredFlushOut = ""
                rejectPrior.onData { recoveredFlushOut += it.toString() }
                rejectPrior.onError { }
                loop.withCurrent {
                    rejectPrior.write(KNodeBuffer.from("a"))
                    rejectPrior.flush().catchError { }
                    rejectPrior.write(KNodeBuffer.from("b"))
                    val f2 = rejectPrior.flush()
                    failGate.reject(KNodeException("boom1", code = "ERR_BOOM1"))
                    f2.thenCompose { rejectPrior.end() }
                }
                loop.run()
                expect(recoveredFlushOut).toBe("b")

                // Calling end() while a prior flush is still pending and then rejects hits priorFlush onRejected
                val rejectEndGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val rejectEndStream = ZlibTransformStream({ _, _ -> rejectEndGate.promise }, stateful = false)
                var endPriorErr: String? = null
                loop.withCurrent {
                    rejectEndStream.write(KNodeBuffer.from("x"))
                    rejectEndStream.flush().catchError { }
                    rejectEndStream.end().catchError { endPriorErr = (it as? KNodeException)?.code }
                    rejectEndGate.reject(KNodeException("prior-end-err", code = "ERR_END_PRIOR"))
                }
                loop.run()
                expect(endPriorErr).toBe("ERR_END_PRIOR")

                // 4. Async flush/end settling AFTER dispose() or fail()
                val dispFlushGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val dispFlushStream = ZlibTransformStream({ _, _ -> dispFlushGate.promise })
                var dispFlushData = 0
                dispFlushStream.onData { dispFlushData++ }
                loop.withCurrent {
                    dispFlushStream.write(KNodeBuffer.from("w"))
                    dispFlushStream.flush()
                    dispFlushStream.dispose()
                    dispFlushGate.resolve(KNodeBuffer.from("ignored"))
                }
                loop.run()
                expect(dispFlushData).toBe(0)

                val failFlushGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val failFlushStream = ZlibTransformStream({ _, _ -> failFlushGate.promise })
                var errCountAfterFail = 0
                failFlushStream.onError { errCountAfterFail++ }
                loop.withCurrent {
                    failFlushStream.write(KNodeBuffer.from("w"))
                    failFlushStream.flush().catchError { }
                    failFlushStream.fail(KNodeException("already-failed", code = "ERR_PRE_FAIL"))
                    failFlushGate.reject(KNodeException("late-err", code = "ERR_LATE"))
                }
                loop.run()
                expect(errCountAfterFail).toBe(1)

                val dispEndGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val dispEndStream = ZlibTransformStream({ _, _ -> dispEndGate.promise })
                var dispEndLifecycle = 0
                dispEndStream.onEnd { dispEndLifecycle++ }
                loop.withCurrent {
                    dispEndStream.end(KNodeBuffer.from("w"))
                    dispEndStream.dispose()
                    dispEndGate.resolve(KNodeBuffer.from("ignored"))
                }
                loop.run()
                expect(dispEndLifecycle).toBe(0)

                val failEndGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val failEndStream = ZlibTransformStream({ _, _ -> failEndGate.promise })
                var failEndErrCount = 0
                failEndStream.onError { failEndErrCount++ }
                loop.withCurrent {
                    failEndStream.end(KNodeBuffer.from("w")).catchError { }
                    failEndStream.fail(KNodeException("pre-fail", code = "ERR_PRE_END"))
                    failEndGate.reject(KNodeException("late-end-err", code = "ERR_LATE_END"))
                }
                loop.run()
                expect(failEndErrCount).toBe(1)

                // !stateful + alreadyFlushed + empty end disposed while priorFlush resolves
                val fastEndGate = KNodePromise.withResolvers<KNodeBuffer>(loop)
                val fastEndStream = ZlibTransformStream({ _, _ -> fastEndGate.promise }, stateful = false)
                var fastEndCount = 0
                fastEndStream.onEnd { fastEndCount++ }
                loop.withCurrent {
                    fastEndStream.write(KNodeBuffer.from("x"))
                    fastEndStream.flush()
                    fastEndStream.end()
                    fastEndStream.dispose()
                    fastEndGate.resolve(KNodeBuffer.from("x"))
                }
                loop.run()
                expect(fastEndCount).toBe(0)

                // fail() after clean dispose() still emits error without re-calling onDispose
                var onDispCalls = 0
                var postDispFailErr: String? = null
                val postDisp = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) }, onDispose = { onDispCalls++ })
                postDisp.onError { postDispFailErr = (it as? KNodeException)?.code }
                postDisp.dispose()
                postDisp.fail(KNodeException("after-dispose", code = "ERR_AFTER_DISPOSE"))
                expect(onDispCalls).toBe(1)
                expect(postDispFailErr).toBe("ERR_AFTER_DISPOSE")

                // 5. readAll() live data+end, live error, live clean close, immediate already-ended & immediate failureError
                val liveReadStream = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) })
                liveReadStream.pause()
                liveReadStream.unshift(KNodeBuffer.from("0-"))
                var liveReadText = ""
                var readAllOnEndedText = ""
                var emptyRead: KNodeBuffer? = KNodeBuffer.from("nonnull")
                loop.withCurrent {
                    liveReadStream.readAll().then { liveReadText = it.toString() }
                    liveReadStream.end(KNodeBuffer.from("1")).thenCompose {
                        liveReadStream.readAll().then { readAllOnEndedText = it.toString() }
                    }.thenCompose {
                        liveReadStream.read(16).then { emptyRead = it }
                    }
                }
                loop.run()
                expect(liveReadText).toBe("0-1")
                expect(readAllOnEndedText).toBe("")
                expect(emptyRead).toBeNull()

                val errReadStream = ZlibTransformStream({ _, _ ->
                    KNodePromise.reject(KNodeException("read-fail", code = "ERR_READ_ALL"))
                })
                var liveReadErrCode: String? = null
                var immediateErrCode: String? = null
                loop.withCurrent {
                    errReadStream.readAll().catchError {
                        liveReadErrCode = (it as? KNodeException)?.code
                        KNodeBuffer.EMPTY
                    }
                    errReadStream.end(KNodeBuffer.from("z")).catchError { }
                }
                loop.run()
                expect(liveReadErrCode).toBe("ERR_READ_ALL")
                loop.withCurrent {
                    errReadStream.readAll().catchError {
                        immediateErrCode = (it as? KNodeException)?.code
                        KNodeBuffer.EMPTY
                    }
                }
                loop.run()
                expect(immediateErrCode).toBe("ERR_READ_ALL")

                // 6. pipe(): endDestination = false, destination.end() rejection, onData queue drain, live error & clean close
                val pipeNoEndSrc = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) })
                pipeNoEndSrc.pause()
                val noEndSink = ZlibTestSink()
                var noEndBytes = -1L
                loop.withCurrent {
                    pipeNoEndSrc.pipe(noEndSink, endDestination = false).then { noEndBytes = it }
                    pipeNoEndSrc.end(KNodeBuffer.from("keep-open"))
                }
                loop.run()
                expect(noEndBytes).toBe(9L)
                expect(noEndSink.finishedFlag).toBe(false)
                expect(noEndSink.chunks.single().toString()).toBe("keep-open")

                // Immediate onData drains already queued buffer when !isPaused
                val drainOnListen = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) })
                drainOnListen.pause()
                loop.withCurrent { drainOnListen.end(KNodeBuffer.from("queued")) }
                loop.run()
                // Clear pausedFlag via unshift+resume or listen while unpaused:
                val unpausedStream = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) })
                unpausedStream.unshift(KNodeBuffer.from("pre-queued"))
                var immediateData = ""
                unpausedStream.onData { immediateData += it.toString() }
                expect(immediateData).toBe("pre-queued")

                // pipe() immediate failureError + live error
                var immediatePipeErr: String? = null
                loop.withCurrent {
                    errReadStream.pipe(ZlibTestSink()).catchError {
                        immediatePipeErr = (it as? KNodeException)?.code
                        -1L
                    }
                }
                loop.run()
                expect(immediatePipeErr).toBe("ERR_READ_ALL")

                val livePipeErrSrc = ZlibTransformStream({ _, _ ->
                    KNodePromise.reject(KNodeException("pipe-async-fail", code = "ERR_PIPE_LIVE"))
                })
                var livePipeErr: String? = null
                loop.withCurrent {
                    livePipeErrSrc.pipe(ZlibTestSink()).catchError {
                        livePipeErr = (it as? KNodeException)?.code
                        -1L
                    }
                    livePipeErrSrc.end(KNodeBuffer.from("x")).catchError { }
                }
                loop.run()
                expect(livePipeErr).toBe("ERR_PIPE_LIVE")

                // pipe() when destination.end() rejects
                val endRejectSink = object : KNodeWritable {
                    private val events = KNodeEventEmitter()
                    override var highWaterMark: Int = 1024
                    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
                    override val isWritable: Boolean = true
                    override val isFinished: Boolean = false
                    override val bytesWritten: Long = 0L
                    override val isDisposed: Boolean = false
                    override fun write(buffer: KNodeBuffer): Boolean = true
                    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> =
                        KNodePromise.reject(KNodeException("dest-end-fail", code = "ERR_DEST_END"), loop)
                    override fun onDrain(listener: () -> Unit): KNodeDisposable = events.subscribe("drain", KNodeEventListener { listener() })
                    override fun onFinish(listener: () -> Unit): KNodeDisposable = events.subscribe("finish", KNodeEventListener { listener() })
                    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
                        events.subscribe("error", KNodeEventListener { args -> (args.firstOrNull() as? Throwable)?.let(listener) })
                    override fun onClose(listener: () -> Unit): KNodeDisposable = events.subscribe("close", KNodeEventListener { listener() })
                    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                    override fun dispose() {}
                }
                val dstEndSrc = ZlibTransformStream({ b, _ -> KNodePromise.resolve(KNodeBuffer.wrap(b)) })
                var dstEndCode: String? = null
                loop.withCurrent {
                    dstEndSrc.pipe(endRejectSink, endDestination = true).catchError {
                        dstEndCode = (it as? KNodeException)?.code
                        -1L
                    }
                    dstEndSrc.end(KNodeBuffer.from("go"))
                }
                loop.run()
                expect(dstEndCode).toBe("ERR_DEST_END")
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }
    }
}
