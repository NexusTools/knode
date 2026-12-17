package com.nexustools.knode.modules.readline

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeAbortController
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
import com.nexustools.knode.runtime.KNodeModuleId
import kotlinx.coroutines.flow.toList

private class RlEdgeReadable : KNodeReadable {
    private val dataListeners = mutableListOf<(KNodeBuffer) -> Unit>()
    private val endListeners = mutableListOf<() -> Unit>()
    private val closeListeners = mutableListOf<() -> Unit>()
    private val errorListeners = mutableListOf<(Throwable) -> Unit>()
    override val isReadable: Boolean = true
    override var isPaused: Boolean = false
    override var isEnded: Boolean = false
    override var bytesRead: Long = 0L
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    fun push(text: String) {
        val buf = KNodeBuffer.from(text)
        bytesRead += buf.length
        for (l in dataListeners.toList()) l(buf)
    }

    fun finish() {
        isEnded = true
        for (l in endListeners.toList()) l()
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
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

private class RlEdgeWritable : KNodeWritable {
    val output = StringBuilder()
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override var bytesWritten: Long = 0L
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun write(buffer: KNodeBuffer): Boolean {
        output.append(buffer.toString())
        bytesWritten += buffer.length
        return true
    }

    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun onDrain(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onFinish(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

@JestSuite("ReadlineEdgeCoverage")
val readlineEdgeCoverageSuite = jestSuite("ReadlineEdgeCoverage") {
    describe("ReadlineInterface, DefaultReadlineModule, and ReadlineAsyncIterator edge cases") {
        it("covers abort signals, question cancellation, cursor editing, ANSI cursor helpers, and async iteration") {
            expect(KNodeReadlineModuleProvider.moduleId).toBe(KNodeModuleId.READLINE)
            expect(KNodeReadlineModuleProvider.create()).toBe(KNodeReadline)

            // 1. Pre-aborted signal creates closed ReadlineInterface
            val preAbort = KNodeAbortController()
            preAbort.abort(KNodeAbortError("pre-aborted"))
            val preClosed = ReadlineInterface(KNodeReadlineOptions(input = RlEdgeReadable(), signal = preAbort.signal))
            expect(preClosed.isDisposed).toBe(true)
            expect { preClosed.write("nope") }.toThrow(KNodeException::class)
            expect.suspending { preClosed.question("q?").await() }.rejects.toThrow()

            // 2. Active ReadlineInterface with question abort, pause/resume, CRLF, and terminal arrow keys
            val input = RlEdgeReadable()
            val output = RlEdgeWritable()
            val loop = KNodeEventLoop()
            val rl = ReadlineInterface(
                KNodeReadlineOptions(
                    input = input,
                    output = output,
                    prompt = "> ",
                    terminal = true,
                    historySize = 2,
                    removeHistoryDuplicates = true
                ),
                loop = loop
            )

            rl.setPrompt("$ ")
            expect(rl.getPrompt()).toBe("$ ")
            rl.prompt(preserveCursor = false)

            var paused = 0
            var resumed = 0
            var sigInts = 0
            val histories = mutableListOf<List<String>>()
            rl.onPause { paused++ }
            rl.onResume { resumed++ }
            rl.onSigInt { sigInts++ }
            rl.onHistory { histories.add(it) }

            rl.pause()
            rl.pause()
            expect(paused).toBe(1)
            rl.resume()
            rl.resume()
            expect(resumed).toBe(1)

            // Question aborted by AbortSignal before answer arrives
            val qAbort = KNodeAbortController()
            val abortedQ = rl.question("Name? ", qAbort.signal)
            qAbort.abort(KNodeAbortError("q-cancelled"))
            expect.suspending { abortedQ.await() }.rejects.toThrow()
            expect.suspending { rl.question("Pre? ", qAbort.signal).await() }.rejects.toThrow()

            // Async iterator + history + terminal edits (backspace, arrows, Ctrl+C, CRLF)
            val linesIter = rl.lines()
            rl.write("abc\u007Fd\r\n") // "abd"
            rl.write("xyz\r")
            rl.write("\u001B[A\u001B[B\u001B[D\u001B[C") // up/down/left/right arrows
            rl.write("abd\n") // duplicate line tests removeHistoryDuplicates
            rl.write("\u0003") // SIGINT triggers sigIntListeners
            expect(sigInts).toBe(1)
            expect(rl.getHistory().size).toBeLessThanOrEqual(2)
            expect(histories.isNotEmpty()).toBe(true)
            expect(rl.cursor).toBe(0)
            expect(rl.line).toBe("")

            // Input end flushes trailing partial line & closes iterator before collecting
            input.push("tail")
            input.finish()
            val collected = linesIter.asFlow().toList()
            expect(collected).toContain("abd")
            expect(collected).toContain("xyz")
            expect(collected).toContain("tail")
            expect(linesIter.next().await()).toBeNull()
            expect(rl.isDisposed).toBe(true)

            // 3. DefaultReadlineModule ANSI escape writers on non-TTY Writable
            val ansiOut = RlEdgeWritable()
            DefaultReadlineModule.clearLine(ansiOut, -1)
            DefaultReadlineModule.clearLine(ansiOut, 1)
            DefaultReadlineModule.clearLine(ansiOut, 0)
            DefaultReadlineModule.clearScreenDown(ansiOut)
            DefaultReadlineModule.cursorTo(ansiOut, 4, null)
            DefaultReadlineModule.cursorTo(ansiOut, 2, 3)
            DefaultReadlineModule.moveCursor(ansiOut, -2, 1)
            DefaultReadlineModule.moveCursor(ansiOut, 3, -1)
            DefaultReadlineModule.moveCursor(ansiOut, 0, 0)
            val rendered = ansiOut.output.toString()
            expect(rendered).toContain("\u001B[1K")
            expect(rendered).toContain("\u001B[0K")
            expect(rendered).toContain("\u001B[2K")
            expect(rendered).toContain("\u001B[0J")
            expect(rendered).toContain("\u001B[5G")
            expect(rendered).toContain("\u001B[4;3H")

            // 4. Split CRLF across chunks, Ctrl-D empty close, Ctrl-C without sigInt listener, and arrow/backspace bounds
            val splitInput = RlEdgeReadable()
            val splitOut = RlEdgeWritable()
            val splitLines = mutableListOf<String>()
            val rl2 = ReadlineInterface(
                KNodeReadlineOptions(input = splitInput, output = splitOut, terminal = false, crlfDelayMs = 5_000L),
                loop = loop
            )
            rl2.onLine { splitLines.add(it) }
            splitInput.push("first\r")
            splitInput.push("\nsecond\n")
            expect(splitLines).toEqual(listOf("first", "second"))
            rl2.close()

            val ttyInput = RlEdgeReadable()
            val ttyOut = RlEdgeWritable()
            val ttyRl = ReadlineInterface(
                KNodeReadlineOptions(input = ttyInput, output = ttyOut, terminal = true, historySize = 3),
                loop = loop
            )
            ttyRl.write("hist1\n")
            ttyRl.write("\u001B[A") // load hist1
            ttyRl.write("\u001B[D\u001B[C\u0008") // left, right, backspace -> "hist"
            ttyRl.write("\u0004") // Ctrl-D ignored when line is non-empty
            expect(ttyRl.isDisposed).toBe(false)
            ttyRl.write("\n") // submit "hist"
            ttyRl.write("\u0004") // Ctrl-D closes when line is empty
            expect(ttyRl.isDisposed).toBe(true)

            val sigIntAutoClose = ReadlineInterface(KNodeReadlineOptions(input = RlEdgeReadable(), terminal = true), loop = loop)
            sigIntAutoClose.write("\u0003") // closes when no sigInt listener
            expect(sigIntAutoClose.isDisposed).toBe(true)
        }
    }
}
