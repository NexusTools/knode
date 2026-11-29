package com.nexustools.knode.modules.console

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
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
    private class MemoryWritable : KNodeWritable {
        private val out = StringBuilder()
        override val isWritable: Boolean = true
        override val isFinished: Boolean = false
        override var bytesWritten: Long = 0L
        override var highWaterMark: Int = 16384
        override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
        override val isDisposed: Boolean = false

        override fun write(buffer: KNodeBuffer): Boolean {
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
        c.group("section")
        c.info("nested", 42)
        c.count("hits")
        c.count("hits")
        c.groupEnd()
        c.countReset("hits")
        c.count("hits")

        c.time("t1")
        c.timeLog("t1", "mid")
        c.timeEnd("t1")

        c.table(listOf(mapOf("name" to "a", "val" to 1), mapOf("name" to "b", "val" to 2)))
        c.assert(true, "should-not-log")
        c.assert(false, "bad value %d", 7)
        c.warn("warn-msg")
        c.error("err-msg")
        c.trace("here")

        val outText = stdout.text()
        assertTrue(outText.contains("hello knode\n"))
        assertTrue(outText.contains("  nested 42\n"))
        assertTrue(outText.contains("  hits: 1\n"))
        assertTrue(outText.contains("  hits: 2\n"))
        assertTrue(outText.contains("hits: 1\n"))
        assertTrue(outText.contains("t1: "))
        assertTrue(outText.contains("(index)"))
        assertTrue(outText.contains("'a'"))

        val errText = stderr.text()
        assertFalse(errText.contains("should-not-log"))
        assertTrue(errText.contains("Assertion failed: bad value 7\n"))
        assertTrue(errText.contains("warn-msg\n"))
        assertTrue(errText.contains("err-msg\n"))
        assertTrue(errText.contains("Trace: here"))

        KNodeModuleRegistry.registerProvider(KNodeConsoleModuleProvider)
        assertSame(KNodeConsole, KNode.console)
        assertSame(KNodeConsole, KNode.require(KNodeModuleId.CONSOLE.specifier))
    }
}
