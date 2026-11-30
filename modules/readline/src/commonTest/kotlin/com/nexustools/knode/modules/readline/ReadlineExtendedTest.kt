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
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadlineExtendedTest {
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

    @Test
    fun readlineHandlesPauseResumeHistoryLimitsQuestionsAbortSignalsAndErrors() {
        val loop = KNodeEventLoop()

        // 1. Pre-aborted signal closes immediately
        val preAborted = KNodeAbortController().apply { abort() }
        val deadRl = KNodeReadline.createInterface(KNodeReadlineOptions(input = FakeReadable(), signal = preAborted.signal))
        assertTrue(deadRl.isDisposed)
        assertFailsWith<KNodeException> { deadRl.write("x") }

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
        assertFalse(input.isPaused) // auto-resumed on init
        assertFalse(rl.terminal)

        var paused = 0
        var resumed = 0
        val historySnapshots = mutableListOf<List<String>>()
        val lines = mutableListOf<String>()
        rl.onPause { paused++ }
        rl.onResume { resumed++ }
        val histDisp = rl.onHistory { historySnapshots.add(it) }
        val lineDisp = rl.onLine { lines.add(it) }

        rl.setPrompt("ps> ")
        assertEquals("ps> ", rl.getPrompt())
        rl.pause()
        assertEquals(1, paused)
        assertTrue(input.isPaused)
        rl.prompt(preserveCursor = false) // auto-resumes
        assertEquals(1, resumed)
        assertTrue(output.out.toString().contains("ps> "))

        rl.write("partial")
        assertEquals("partial", rl.line)
        assertEquals(7, rl.cursor)
        rl.prompt(preserveCursor = true)
        assertEquals(7, rl.cursor)
        rl.write("\none\ntwo\nthree\n")
        assertEquals(listOf("three", "two"), rl.getHistory())
        assertEquals(listOf("partial", "one", "two", "three"), lines)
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
        assertTrue(preAbortedQErr is KNodeAbortError)
        assertEquals("cancelled question", abortedQErr?.message)
        assertEquals("ERR_USE_AFTER_CLOSE", (closedQErr as? KNodeException)?.code)
        assertTrue(rl.isDisposed)

        // Active interface AbortSignal rejects pending questions with ABORT_ERR and closes interface
        val abortInput = FakeReadable()
        val abortRl = ReadlineInterface(KNodeReadlineOptions(input = abortInput, terminal = false, signal = liveAbort.signal), loop)
        loop.withCurrent {
            abortRl.question("q3? ").catchError { ifaceAbortQErr = it; "" }
            liveAbort.abort(KNodeAbortError("interface aborted"))
        }
        loop.run()
        assertEquals("ABORT_ERR", (ifaceAbortQErr as? KNodeAbortError)?.code)
        assertEquals("interface aborted", ifaceAbortQErr?.message)
        assertTrue(abortRl.isDisposed)

        // Question on already-closed interface rejects
        var afterCloseQErr: Throwable? = null
        loop.withCurrent {
            rl.question("after").catchError { afterCloseQErr = it; "" }
        }
        loop.run()
        assertEquals("ERR_USE_AFTER_CLOSE", (afterCloseQErr as? KNodeException)?.code)

        // Input error rejects pending question
        val errInput = FakeReadable()
        val errRl = ReadlineInterface(KNodeReadlineOptions(input = errInput, terminal = false), loop)
        var inputErrSeen: Throwable? = null
        loop.withCurrent {
            errRl.question("wait? ").catchError { inputErrSeen = it; "" }
            errInput.fail(IllegalStateException("read failed"))
        }
        loop.run()
        assertEquals("read failed", inputErrSeen?.message)
        errRl.dispose()
    }

    @Test
    fun terminalModeEditingHistoryArrowsSigIntCtrlDAndAsyncIteratorWork() {
        val loop = KNodeEventLoop()
        val input = FakeReadable()
        val output = FakeTtyWritable()
        val rl = ReadlineInterface(KNodeReadlineOptions(input = input, output = output, terminal = true), loop)
        assertTrue(rl.terminal)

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
        assertEquals(1, sigInts)
        // Ctrl+D on non-empty line does not close
        input.push("keep\u0004\n")
        assertFalse(rl.isDisposed)
        // Ctrl+D on empty line closes
        input.push("\u0004")
        assertTrue(rl.isDisposed)
        sigDisp.dispose()

        assertEquals(listOf("abc", "first", "fir!st", "keep"), lines)

        // SIGINT without listener closes terminal interface
        val input2 = FakeReadable()
        val rl2 = ReadlineInterface(KNodeReadlineOptions(input = input2, terminal = true), loop)
        input2.push("\u0003")
        assertTrue(rl2.isDisposed)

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
        assertEquals(listOf("L1", "L2"), collected)
        assertTrue(iter.isDisposed)

        // Closed interface creates already-disposed iterator returning null
        val closedIter = flowRl.lines()
        assertTrue(closedIter.isDisposed)
        var nullNext: String? = "non-null"
        loop.withCurrent {
            closedIter.next().then { nullNext = it }
        }
        loop.run()
        assertNull(nullNext)
    }

    @Test
    fun ttyDelegationAndAllKeypressSequencesAreParsed() {
        val ttyOut = FakeTtyWritable()
        KNodeReadline.clearLine(ttyOut, -1)
        KNodeReadline.clearScreenDown(ttyOut)
        KNodeReadline.cursorTo(ttyOut, 1, null)
        KNodeReadline.moveCursor(ttyOut, 2, -3)
        assertEquals("[TTY:CL:-1][TTY:CSD][TTY:CT:1,null][TTY:MC:2,-3]", ttyOut.out.toString())

        val input = FakeReadable()
        val keys = mutableListOf<KeyEvent>()
        val disp = KNodeReadline.emitKeypressEvents(input) { _, k -> keys.add(k) }
        input.push("\u001B[A\u001B[B\u001B[C\u001B[D\u001B[H\u001B[F\u001B[Z")
        input.push("\u001Bx\r\n\t\u0008\u0001Z\u001B")
        disp.dispose()

        assertEquals(
            listOf("up", "down", "right", "left", "home", "end", "escape", "x", "return", "enter", "tab", "backspace", "a", "z", "escape"),
            keys.map { it.name }
        )
        assertTrue(keys[7].meta)
        assertTrue(keys[12].ctrl)
        assertTrue(keys[13].shift)
    }
}
