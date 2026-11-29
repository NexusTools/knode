package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.modules.readline.KNodeReadline
import com.nexustools.knode.modules.readline.KeyEvent
import com.nexustools.knode.modules.readline.ReadlinePromises
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class LoopbackRlReadable : KNodeReadable {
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

private class LoopbackRlWritable : KNodeWritable {
    val sb = StringBuilder()
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override var bytesWritten: Long = 0L
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun write(buffer: KNodeBuffer): Boolean {
        sb.append(buffer.toString())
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

@JestSuite("ReadlineConformance")
val readlineConformanceSpec = jestSuite("ReadlineConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:readline edge cases mirrored from test-readline-*.js") {
        it("splits CR/LF chunks, answers questions, maintains history, and emits ANSI/keypress events") {
            val rlMod = KNode.readline
            expect(KNode.require(KNodeModuleId.READLINE.specifier)).toBe(rlMod)

            val input = LoopbackRlReadable()
            val output = LoopbackRlWritable()
            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect {
                    rlMod.createInterface(KNodeReadlineOptions(input = input, output = output))
                }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val lines = mutableListOf<String>()
            var closed = false
            var answer: String? = null

            ConformanceLoopHelper.runCallbacks { loop, finish ->
                val rl = ReadlinePromises.createInterface(
                    KNodeReadlineOptions(
                        input = input,
                        output = output,
                        prompt = "> ",
                        removeHistoryDuplicates = true
                    ),
                    loop
                )
                rl.onLine { lines.add(it) }
                rl.onClose {
                    closed = true
                    if (answer != null) finish(null)
                }
                rl.question("Who? ").then {
                    answer = it
                    if (closed) finish(null)
                }.catchError { err -> finish(err) }
                input.push("Bob\r")
                input.push("\nalpha")
                input.push(" line\nbeta")
                input.finish()
            }

            expect(answer).toBe("Bob")
            expect(lines).toEqual(listOf("alpha line", "beta"))
            expect(closed).toBe(true)
            expect(output.sb.toString()).toContain("Who? ")

            val ansiOut = LoopbackRlWritable()
            KNodeReadline.cursorTo(ansiOut, 4, 2)
            KNodeReadline.moveCursor(ansiOut, -2, 1)
            KNodeReadline.clearLine(ansiOut, 0)
            KNodeReadline.clearScreenDown(ansiOut)
            expect(ansiOut.sb.toString()).toBe("\u001B[3;5H\u001B[2D\u001B[1B\u001B[2K\u001B[0J")

            val keys = mutableListOf<KeyEvent>()
            val disp = KNodeReadline.emitKeypressEvents(input) { _, k -> keys.add(k) }
            input.push("\u001B[A\u0003x")
            disp.dispose()
            expect(keys.map { it.name }).toEqual(listOf("up", "c", "x"))
            expect(keys[1].ctrl).toBe(true)
        }
    }
}
