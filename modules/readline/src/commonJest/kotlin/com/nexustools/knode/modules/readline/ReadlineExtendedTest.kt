package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeAbortError
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList

private class FakeReadable : KNodeReadable {
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    override val isReadable: Boolean = true
    override var isPaused: Boolean = true
    override var isEnded: Boolean = false
    override var bytesRead: Long = 0L
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override var isDisposed: Boolean = false

    fun push(text: String) {
        val buf = KNodeBuffer.from(text)
        bytesRead += buf.length
        for (l in dataListeners.toList()) l(buf)
    }

    fun fail(err: Throwable) {
        for (l in errorListeners.toList()) l(err)
    }

    fun end() {
        isEnded = true
        for (l in endListeners.toList()) l()
    }

    fun closeStream() {
        isDisposed = true
        for (l in closeListeners.toList()) l()
    }

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = KNodePromise.resolve(null)
    override fun readAll(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.EMPTY)
    override fun pause(): KNodeReadable { isPaused = true; return this }
    override fun resume(): KNodeReadable { isPaused = false; return this }
    override fun unshift(buffer: KNodeBuffer) {}
    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> = KNodePromise.resolve(0L)
    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        dataListeners.add(listener)
        return object : KNodeDisposable { override fun dispose() { dataListeners.remove(listener) } }
    }
    override fun onEnd(listener: () -> Unit): KNodeDisposable {
        endListeners.add(listener)
        return object : KNodeDisposable { override fun dispose() { endListeners.remove(listener) } }
    }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
        errorListeners.add(listener)
        return object : KNodeDisposable { override fun dispose() { errorListeners.remove(listener) } }
    }
    override fun onClose(listener: () -> Unit): KNodeDisposable {
        closeListeners.add(listener)
        return object : KNodeDisposable { override fun dispose() { closeListeners.remove(listener) } }
    }
    override fun close(): KNodePromise<Unit> { closeStream(); return KNodePromise.resolve(Unit) }
    override fun dispose() { closeStream() }
}

private class FakeTtyWritable : KNodeEventEmitter(), KNodeTtyWriteStream {
    val out = StringBuilder()
    override val isTTY: Boolean = true
    override val columns: Int = 80
    override val rows: Int = 24
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override val bytesWritten: Long get() = out.length.toLong()
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun clearLine(dir: Int): Boolean { out.append("[TTY:CL:$dir]"); return true }
    override fun clearScreenDown(): Boolean { out.append("[TTY:CSD]"); return true }
    override fun cursorTo(x: Int, y: Int?): Boolean { out.append("[TTY:CT:$x,$y]"); return true }
    override fun moveCursor(dx: Int, dy: Int): Boolean { out.append("[TTY:MC:$dx,$dy]"); return true }
    override fun getColorDepth(): Int = 24
    override fun hasColors(count: Int): Boolean = true
    override fun onResize(listener: () -> Unit): KNodeDisposable = subscribe("resize", KNodeEventListener { listener() })

    override fun write(buffer: KNodeBuffer): Boolean {
        out.append(buffer.toString())
        return true
    }
    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun onDrain(listener: () -> Unit): KNodeDisposable = subscribe("drain", KNodeEventListener { listener() })
    override fun onFinish(listener: () -> Unit): KNodeDisposable = subscribe("finish", KNodeEventListener { listener() })
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = subscribe("error", KNodeEventListener { })
    override fun onClose(listener: () -> Unit): KNodeDisposable = subscribe("close", KNodeEventListener { listener() })
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

@JestSuite("ReadlineExtended")
val readlineExtendedSuite = jestSuite("ReadlineExtended") {
    describe("ReadlineExtended") {
        it("readlineHandlesPauseResumeHistoryLimitsQuestionsAbortSignalsAndErrors") {
            val loop = KNodeEventLoop()

            // 1. Pre-aborted signal closes immediately
            val preAborted = KNodeAbortController().apply { abort() }
            val deadRl = KNodeReadline.createInterface(KNodeReadlineOptions(input = FakeReadable(), signal = preAborted.signal))
            expect(deadRl.isDisposed).toBe(true)
            expect { deadRl.write("x") }.toThrow(KNodeException::class)

            // 2. Non-terminal pause/resume, prompt, history cap, removeHistoryDuplicates=false, question abort & close
            val input = FakeReadable()
            val output = FakeTtyWritable()
            val liveAbort = KNodeAbortController()
            val rl = ReadlineInterface(
                KNodeReadlineOptions(
                    input = input,
                    output = output,
                    prompt = ">> ",
                    historySize = 2,
                    removeHistoryDuplicates = false,
                    terminal = false,
                    signal = liveAbort.signal
                ),
                loop
            )
            expect(input.isPaused).toBe(false) // auto-resumed on init
            expect(rl.terminal).toBe(false)

            var paused = 0
            var resumed = 0
            val historySnapshots = mutableListOf<List<String>>()
            val lines = mutableListOf<String>()
            rl.onPause { paused++ }
            rl.onResume { resumed++ }
            val histDisp = rl.onHistory { historySnapshots.add(it) }
            val lineDisp = rl.onLine { lines.add(it) }

            rl.setPrompt("ps> ")
            expect(rl.getPrompt()).toBe("ps> ")
            rl.pause()
            expect(paused).toBe(1)
            expect(input.isPaused).toBe(true)
            rl.prompt(preserveCursor = false) // auto-resumes
            expect(resumed).toBe(1)
            expect(output.out.toString()).toContain("ps> ")

            rl.write("partial")
            expect(rl.line).toBe("partial")
            expect(rl.cursor).toBe(7)
            rl.prompt(preserveCursor = true)
            expect(rl.cursor).toBe(7)
            rl.write("\none\ntwo\nthree\n")
            expect(rl.getHistory()).toEqual(listOf("three", "two"))
            expect(lines).toEqual(listOf("partial", "one", "two", "three"))
            histDisp.dispose()
            lineDisp.dispose()

            // Question with pre-aborted & active AbortSignal, close() rejection, & abort rejection
            var preAbortedQErr: Throwable? = null
            var abortedQErr: Throwable? = null
            var closedQErr: Throwable? = null
            var ifaceAbortQErr: Throwable? = null
            val qAbort = KNodeAbortController()
            loop.withCurrent {
                rl.question("never", preAborted.signal).catchError { preAbortedQErr = it; "" }
                rl.question("q1? ", qAbort.signal).catchError { abortedQErr = it; "" }
                qAbort.abort(KNodeAbortError("cancelled question"))
                rl.question("q2? ").catchError { closedQErr = it; "" }
                rl.close()
            }
            loop.run()
            expect(preAbortedQErr is KNodeAbortError).toBe(true)
            expect(abortedQErr?.message).toBe("cancelled question")
            expect((closedQErr as? KNodeException)?.code).toBe("ERR_USE_AFTER_CLOSE")
            expect(rl.isDisposed).toBe(true)

            // Active interface AbortSignal rejects pending questions with ABORT_ERR and closes interface
            val abortInput = FakeReadable()
            val abortRl = ReadlineInterface(KNodeReadlineOptions(input = abortInput, terminal = false, signal = liveAbort.signal), loop)
            loop.withCurrent {
                abortRl.question("q3? ").catchError { ifaceAbortQErr = it; "" }
                liveAbort.abort(KNodeAbortError("interface aborted"))
            }
            loop.run()
            expect((ifaceAbortQErr as? KNodeAbortError)?.code).toBe("ABORT_ERR")
            expect(ifaceAbortQErr?.message).toBe("interface aborted")
            expect(abortRl.isDisposed).toBe(true)

            // Question on already-closed interface rejects
            var afterCloseQErr: Throwable? = null
            loop.withCurrent {
                rl.question("after").catchError { afterCloseQErr = it; "" }
            }
            loop.run()
            expect((afterCloseQErr as? KNodeException)?.code).toBe("ERR_USE_AFTER_CLOSE")

            // Input error rejects pending question
            val errInput = FakeReadable()
            val errRl = ReadlineInterface(KNodeReadlineOptions(input = errInput, terminal = false), loop)
            var inputErrSeen: Throwable? = null
            loop.withCurrent {
                errRl.question("wait? ").catchError { inputErrSeen = it; "" }
                errInput.fail(IllegalStateException("read failed"))
            }
            loop.run()
            expect(inputErrSeen?.message).toBe("read failed")
            errRl.dispose()
        }

        it("terminalModeEditingHistoryArrowsSigIntCtrlDAndAsyncIteratorWork") {
            val loop = KNodeEventLoop()
            val input = FakeReadable()
            val output = FakeTtyWritable()
            val rl = ReadlineInterface(KNodeReadlineOptions(input = input, output = output, terminal = true), loop)
            expect(rl.terminal).toBe(true)

            val lines = mutableListOf<String>()
            var sigInts = 0
            rl.onLine { lines.add(it) }
            val sigDisp = rl.onSigInt { sigInts++ }

            // Type "abx", backspace, "c", Enter -> "abc"
            input.push("abx\u007Fc\r")
            // Empty Ctrl+D ignored when line non-empty, arrows navigate history & insert mid-line
            input.push("first\n")
            input.push("\u001B[A") // up -> "first"
            input.push("\u001B[B") // down -> ""
            input.push("\u001B[A") // up -> "first"
            input.push("\u001B[D\u001B[D!") // left x2, insert '!' -> "fir!st"
            input.push("\u001B[C") // right
            input.push("\r\n")
            // SIGINT invokes listener
            input.push("\u0003")
            expect(sigInts).toBe(1)
            // Ctrl+D on non-empty line does not close
            input.push("keep\u0004\n")
            expect(rl.isDisposed).toBe(false)
            // Ctrl+D on empty line closes
            input.push("\u0004")
            expect(rl.isDisposed).toBe(true)
            sigDisp.dispose()

            expect(lines).toEqual(listOf("abc", "first", "fir!st", "keep"))

            // SIGINT without listener closes terminal interface
            val input2 = FakeReadable()
            val rl2 = ReadlineInterface(KNodeReadlineOptions(input = input2, terminal = true), loop)
            input2.push("\u0003")
            expect(rl2.isDisposed).toBe(true)

            // ReadlineAsyncIterator buffering, awaiting, asFlow, and dispose
            val flowInput = FakeReadable()
            val flowRl = ReadlineInterface(KNodeReadlineOptions(input = flowInput, terminal = false), loop)
            val iter = flowRl.lines()
            flowInput.push("L1\nL2\n")
            flowInput.end()
            var collected = emptyList<String>()
            loop.withCurrent {
                KNodePromise.async(CoroutineScope(Dispatchers.Unconfined), loop) {
                    iter.asFlow().toList()
                }.then {
                    collected = it
                }
            }
            loop.run()
            expect(collected).toEqual(listOf("L1", "L2"))
            expect(iter.isDisposed).toBe(true)

            // Closed interface creates already-disposed iterator returning null
            val closedIter = flowRl.lines()
            expect(closedIter.isDisposed).toBe(true)
            var nullNext: String? = "non-null"
            loop.withCurrent {
                closedIter.next().then { nullNext = it }
            }
            loop.run()
            expect(nullNext).toBeNull()
        }

        it("ttyDelegationAndAllKeypressSequencesAreParsed") {
            val ttyOut = FakeTtyWritable()
            KNodeReadline.clearLine(ttyOut, -1)
            KNodeReadline.clearScreenDown(ttyOut)
            KNodeReadline.cursorTo(ttyOut, 1, null)
            KNodeReadline.moveCursor(ttyOut, 2, -3)
            expect(ttyOut.out.toString()).toBe("[TTY:CL:-1][TTY:CSD][TTY:CT:1,null][TTY:MC:2,-3]")

            val input = FakeReadable()
            val keys = mutableListOf<KeyEvent>()
            val disp = KNodeReadline.emitKeypressEvents(input) { _, k -> keys.add(k) }
            input.push("\u001B[A\u001B[B\u001B[C\u001B[D\u001B[H\u001B[F\u001B[Z")
            input.push("\u001Bx\r\n\t\u0008\u0001Z\u001B")
            disp.dispose()

            expect(keys.map { it.name }).toEqual(
                listOf("up", "down", "right", "left", "home", "end", "escape", "x", "return", "enter", "tab", "backspace", "a", "z", "escape")
            )
            expect(keys[7].meta).toBe(true)
            expect(keys[12].ctrl).toBe(true)
            expect(keys[13].shift).toBe(true)
        }
    }
}
