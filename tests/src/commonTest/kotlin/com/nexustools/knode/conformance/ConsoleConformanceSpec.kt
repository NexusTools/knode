package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.console.Console
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class CaptureWritable : KNodeWritable {
    private val sb = StringBuilder()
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

    fun captured(): String = sb.toString()
}

@JestSuite("ConsoleConformance")
val consoleConformanceSpec = jestSuite("ConsoleConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:console edge cases mirrored from test-console-*.js") {
        it("formats stdout/stderr streams, nested groups, counters, timers, tables, assert, and trace") {
            val out = CaptureWritable()
            val err = CaptureWritable()
            val c = Console(stdout = out, stderr = err)

            c.log("msg %s=%d", "x", 9)
            c.group("outer")
            c.info("inside")
            c.count("calls")
            c.count("calls")
            c.groupEnd()
            c.countReset("calls")
            c.count("calls")

            c.time("op")
            c.timeLog("op", "step")
            c.timeEnd("op")

            c.table(listOf(mapOf("id" to 1, "name" to "alpha")))
            c.assert(true, "hidden")
            c.assert(false, "failed %s", "check")
            c.warn("w1")
            c.error("e1")
            c.trace("stack")

            val outText = out.captured()
            expect(outText).toContain("msg x=9\n")
            expect(outText).toContain("  inside\n")
            expect(outText).toContain("  calls: 1\n")
            expect(outText).toContain("  calls: 2\n")
            expect(outText).toContain("calls: 1\n")
            expect(outText).toContain("op: ")
            expect(outText).toContain("(index)")
            expect(outText).toContain("'alpha'")

            val errText = err.captured()
            expect(errText).not.toContain("hidden")
            expect(errText).toContain("Assertion failed: failed check\n")
            expect(errText).toContain("w1\n")
            expect(errText).toContain("e1\n")
            expect(errText).toContain("Trace: stack")

            val created = KNode.console.createConsole(out, err)
            created.log("via-module")
            expect(out.captured()).toContain("via-module\n")
            expect(KNode.require(KNodeModuleId.CONSOLE.specifier)).toBeNotNull()
        }
    }
}
