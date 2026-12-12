package com.nexustools.knode.modules.readline

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class MockReadable : KNodeReadable {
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

private class MockWritable : KNodeWritable {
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

@JestSuite("KNodeReadline")
val knodeReadlineSuite = jestSuite("KNodeReadline") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodeReadline") {
        it("readlineSplitsLinesAcrossChunksAnswersQuestionsAndStreamsAsyncIterator") {
            val input = MockReadable()
            val output = MockWritable()
            val loop = KNodeEventLoop()
            val linesSeen = mutableListOf<String>()
            var closed = false
            var answer: String? = null
            val iterated = mutableListOf<String>()

            loop.withCurrent {
                val rl = ReadlinePromises.createInterface(
                    KNodeReadlineOptions(
                        input = input,
                        output = output,
                        prompt = "> ",
                        removeHistoryDuplicates = true,
                        crlfDelayMs = 5000L
                    ),
                    loop
                )
                rl.onLine { linesSeen.add(it) }
                rl.onClose { closed = true }
                val iter = rl.lines()

                rl.question("Name? ").then { answer = it }
                input.push("Alice\r")
                input.push("\nfirst")
                input.push(" line\nsecond")
                input.finish()

                iter.next().then { v1 ->
                    if (v1 != null) iterated.add(v1)
                    iter.next().then { v2 ->
                        if (v2 != null) iterated.add(v2)
                        iter.next().then { v3 ->
                            if (v3 != null) iterated.add(v3)
                        }
                    }
                }
                expect(rl.getHistory()).toEqual(listOf("second", "first line", "Alice"))
            }
            loop.run()

            expect(answer).toBe("Alice")
            expect(linesSeen).toEqual(listOf("first line", "second"))
            expect(iterated).toEqual(listOf("first line", "second"))
            expect(closed).toBe(true)
            expect(output.output.toString()).toContain("Name? ")
        }

        it("ansiCursorHelpersAndKeypressEventsWork") {
            val out = MockWritable()
            KNodeReadline.cursorTo(out, 4, 2)
            KNodeReadline.moveCursor(out, -2, 1)
            KNodeReadline.clearLine(out, 0)
            KNodeReadline.clearScreenDown(out)
            expect(out.output.toString()).toBe("\u001B[3;5H\u001B[2D\u001B[1B\u001B[2K\u001B[0J")

            val input = MockReadable()
            val keys = mutableListOf<KeyEvent>()
            val disp = KNodeReadline.emitKeypressEvents(input) { _, key -> keys.add(key) }
            input.push("\u001B[A\u0003a")
            disp.dispose()

            expect(keys.map { it.name }).toEqual(listOf("up", "c", "a"))
            expect(keys[1].ctrl).toBe(true)

            KNodeModuleRegistry.registerProvider(KNodeReadlineModuleProvider)
            expect(KNode.readline).toBe(KNodeReadline)
            expect(KNode.require(KNodeModuleId.READLINE.specifier)).toBe(KNodeReadline)
        }
    }
}
