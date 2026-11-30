package com.nexustools.knode.modules.console

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeConsoleTest {
    private class MemoryWritable(
        private val throwOnWrite: Boolean = false
    ) : KNodeWritable {
        private val out = StringBuilder()
        override val isWritable: Boolean = true
        override val isFinished: Boolean = false
        override var bytesWritten: Long = 0L
        override var highWaterMark: Int = 16384
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isDisposed: Boolean = false

        override fun write(buffer: KNodeBuffer): Boolean {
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

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun consoleLogsFormatsGroupsCountsTimesTablesAndAsserts() {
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
        assertTrue(outText.contains("hello knode\n"))
        assertTrue(outText.contains("dbg 1\n"))
        assertTrue(outText.contains("{ k: 'v' }\n"))
        assertTrue(outText.contains("  nested 42\n"))
        assertTrue(outText.contains("  hits: 1\n"))
        assertTrue(outText.contains("  hits: 2\n"))
        assertTrue(outText.contains("hits: 1\n"))
        assertTrue(outText.contains("t1: "))
        assertTrue(outText.contains("(index)"))
        assertTrue(outText.contains("'a'"))
        assertTrue(outText.contains("(empty)"))
        assertTrue(outText.contains("null\n"))
        assertTrue(outText.contains("12345\n"))
        assertTrue(outText.contains("\u001B[2J\u001B[3J\u001B[H"))

        val errText = stderr.text()
        assertFalse(errText.contains("should-not-log"))
        assertTrue(errText.contains("Assertion failed: bad value 7\n"))
        assertTrue(errText.contains("Assertion failed\n"))
        assertTrue(errText.contains("Label 't1' already exists"))
        assertTrue(errText.contains("No such label 'missing-timer'"))
        assertTrue(errText.contains("No such label 't1'"))
        assertTrue(errText.contains("Count for 'missing-counter' does not exist"))
        assertTrue(errText.contains("warn-msg\n"))
        assertTrue(errText.contains("err-msg\n"))
        assertTrue(errText.contains("Trace: here"))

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
        val derived = c.createConsole(stdout, stderr)
        derived.log("derived-ok")
        assertTrue(stdout.text().contains("derived-ok\n"))
        assertEquals(0L, failingOut.bytesWritten)

        KNodeModuleRegistry.registerProvider(KNodeConsoleModuleProvider)
        assertSame(KNodeConsole, KNode.console)
        assertSame(KNodeConsole, KNode.require(KNodeModuleId.CONSOLE.specifier))
    }
}
