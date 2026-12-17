package com.nexustools.knode.modules.console

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeUtilInspectOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId

private class ConsoleEdgeWritable : KNodeWritable {
    val chunks = mutableListOf<String>()
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override var bytesWritten: Long = 0L
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun write(buffer: KNodeBuffer): Boolean {
        chunks.add(buffer.toString())
        bytesWritten += buffer.length
        return true
    }

    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (finalBuffer != null && finalBuffer.length > 0) write(finalBuffer)
        return KNodePromise.resolve(Unit)
    }

    override fun onDrain(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onFinish(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

@JestSuite("ConsoleEdge")
val consoleEdgeSuite = jestSuite("ConsoleEdge") {
    describe("Console table, options, group, trace, assert, clear, and provider") {
        it("covers empty/nested tables, ConsoleOptions, trace/assert variants, and clear") {
            expect(KNodeConsoleModuleProvider.moduleId).toBe(KNodeModuleId.CONSOLE)
            expect(KNodeConsoleModuleProvider.create()).toBe(KNodeConsole)

            val stdout = ConsoleEdgeWritable()
            val stderr = ConsoleEdgeWritable()

            val console = Console(
                ConsoleOptions(
                    stdout = stdout,
                    stderr = stderr,
                    ignoreErrors = false,
                    colorMode = false,
                    groupIndentation = 2,
                    inspectOptions = KNodeUtilInspectOptions()
                )
            )

            console.table(null)
            console.table(emptyList<Any>())
            console.table(emptyArray<Any>())
            console.table(emptyMap<String, Any>())
            console.table("scalar")
            console.table(arrayOf(listOf("a", null), arrayOf(1, 2), "raw"))
            console.table(mapOf("row1" to mapOf("colA" to 1, "colB" to "x")), properties = listOf("colA"))

            console.assert(true, "should not print")
            console.assert(false)
            console.trace()
            console.group()
            console.log("indented")
            console.groupEnd()
            console.groupEnd()
            console.time("dup")
            console.time("dup")
            console.timeLog("missing")
            console.timeEnd("missing")
            console.countReset("missing")
            console.clear()

            stdout.end().await()
            stderr.end().await()
            val out = stdout.chunks.joinToString("")
            val err = stderr.chunks.joinToString("")
            expect(out).toContain("(empty)")
            expect(out).toContain("colA")
            expect(out).toContain("  indented")
            expect(err).toContain("Assertion failed")
            expect(err).toContain("Trace")
            expect(err).toContain("Warning: Label 'dup'")
        }
    }
}
