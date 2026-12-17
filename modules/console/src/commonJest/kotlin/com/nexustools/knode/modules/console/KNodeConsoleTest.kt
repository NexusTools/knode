package com.nexustools.knode.modules.console

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CancellationException

private class MemoryWritable(
    private val throwOnWrite: Boolean = false,
    private val customThrowable: Throwable? = null
) : KNodeWritable {
    private val out = StringBuilder()
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override var bytesWritten: Long = 0L
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun write(buffer: KNodeBuffer): Boolean {
        customThrowable?.let { throw it }
        if (throwOnWrite) throw IllegalStateException("write boom")
        out.append(buffer.toString())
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

    fun text(): String = out.toString()
}

@JestSuite("KNodeConsole")
val knodeConsoleSuite = jestSuite("KNodeConsole") {
    describe("KNodeConsole") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("consoleLogsFormatsGroupsCountsTimesTablesAndAsserts") {
            val stdout = MemoryWritable()
            val stderr = MemoryWritable()
            val c = Console(stdout = stdout, stderr = stderr)

            c.log("hello %s", "knode")
            c.debug("dbg", 1)
            c.dir(mapOf("k" to "v"), KNodeUtilInspectOptions(colors = false, compact = true))
            c.group("section")
            c.info("nested", 42)
            c.count("hits")
            c.count("hits")
            c.groupEnd()
            c.groupEnd() // safe floor at 0
            c.countReset("hits")
            c.countReset("missing-counter")
            c.count("hits")

            c.time("t1")
            c.time("t1") // duplicate label warning
            c.timeLog("t1", "mid")
            c.timeLog("missing-timer")
            c.timeEnd("t1")
            c.timeEnd("t1") // missing after end

            c.table(listOf(mapOf("name" to "a", "val" to 1), mapOf("name" to "b", "val" to 2)), listOf("name"))
            c.table(mapOf("row1" to listOf(10, 20)))
            c.table(arrayOf("x", "y"))
            c.table(emptyList<Any>())
            c.table(null)
            c.table(12345)

            c.assert(true, "should-not-log")
            c.assert(false, "bad value %d", 7)
            c.assert(false)
            c.warn("warn-msg")
            c.error("err-msg")
            c.trace("here")
            c.trace()
            c.clear()

            val outText = stdout.text()
            expect(outText).toContain("hello knode\n")
            expect(outText).toContain("dbg 1\n")
            expect(outText).toContain("{ k: 'v' }\n")
            expect(outText).toContain("  nested 42\n")
            expect(outText).toContain("  hits: 1\n")
            expect(outText).toContain("  hits: 2\n")
            expect(outText).toContain("hits: 1\n")
            expect(outText).toContain("t1: ")
            expect(outText).toContain("(index)")
            expect(outText).toContain("'a'")
            expect(outText).toContain("(empty)")
            expect(outText).toContain("null\n")
            expect(outText).toContain("12345\n")
            expect(outText).toContain("\u001B[2J\u001B[3J\u001B[H")

            val errText = stderr.text()
            expect(errText).not.toContain("should-not-log")
            expect(errText).toContain("Assertion failed: bad value 7\n")
            expect(errText).toContain("Assertion failed\n")
            expect(errText).toContain("Label 't1' already exists")
            expect(errText).toContain("No such label 'missing-timer'")
            expect(errText).toContain("No such label 't1'")
            expect(errText).toContain("Count for 'missing-counter' does not exist")
            expect(errText).toContain("warn-msg\n")
            expect(errText).toContain("err-msg\n")
            expect(errText).toContain("Trace: here")

            // ConsoleOptions + ignoreErrors + createConsole
            val failingOut = MemoryWritable(throwOnWrite = true)
            val silentConsole = Console(
                ConsoleOptions(
                    stdout = failingOut,
                    stderr = failingOut,
                    ignoreErrors = true,
                    colorMode = false,
                    groupIndentation = 4
                )
            )
            silentConsole.log("ignored error")
            expect(silentConsole.ignoredErrorCount()).toBe(1)
            expect(silentConsole.lastIgnoredError()?.message).toBe("write boom")

            val cancelConsole = Console(
                stdout = MemoryWritable(customThrowable = CancellationException("cancelled")),
                ignoreErrors = true
            )
            expect { cancelConsole.log("propagate cancel") }.toThrow(CancellationException::class)

            val fatalErrorConsole = Console(
                stdout = MemoryWritable(customThrowable = AssertionError("fatal")),
                ignoreErrors = true
            )
            expect { fatalErrorConsole.log("propagate error") }.toThrow(AssertionError::class)

            val strictConsole = Console(stdout = failingOut, ignoreErrors = false)
            expect { strictConsole.log("rethrow") }.toThrow(IllegalStateException::class)

            val derived = c.createConsole(stdout, stderr)
            derived.log("derived-ok")
            expect(stdout.text()).toContain("derived-ok\n")
            expect(failingOut.bytesWritten).toBe(0L)

            KNodeModuleRegistry.registerProvider(KNodeConsoleModuleProvider)
            expect(KNode.console).toBe(KNodeConsole)
            expect(KNode.require(KNodeModuleId.CONSOLE.specifier)).toBe(KNodeConsole)
        }
    }
}
