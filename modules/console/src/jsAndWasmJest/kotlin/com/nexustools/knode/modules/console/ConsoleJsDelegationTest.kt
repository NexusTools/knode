package com.nexustools.knode.modules.console

import com.nexustools.knode.api.KNodeConsoleModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeConsoleWritable : KNodeWritable {
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override val bytesWritten: Long = 0L
    override var highWaterMark: Int = 1024
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false
    override fun write(buffer: KNodeBuffer): Boolean = true
    override fun write(text: String, encoding: KNodeBufferEncoding): Boolean = true
    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun onDrain(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onFinish(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

private class FakeConsoleModule : KNodeConsoleModule {
    val calls = mutableListOf<String>()
    override fun log(vararg args: Any?) { calls.add("log") }
    override fun info(vararg args: Any?) { calls.add("info") }
    override fun warn(vararg args: Any?) { calls.add("warn") }
    override fun error(vararg args: Any?) { calls.add("error") }
    override fun debug(vararg args: Any?) { calls.add("debug") }
    override fun trace(vararg args: Any?) { calls.add("trace") }
    override fun assert(condition: Boolean, vararg args: Any?) { calls.add("assert") }
    override fun time(label: String) { calls.add("time") }
    override fun timeLog(label: String, vararg args: Any?) { calls.add("timeLog") }
    override fun timeEnd(label: String) { calls.add("timeEnd") }
    override fun count(label: String) { calls.add("count") }
    override fun countReset(label: String) { calls.add("countReset") }
    override fun group(vararg labels: Any?) { calls.add("group") }
    override fun groupEnd() { calls.add("groupEnd") }
    override fun clear() { calls.add("clear") }
    override fun createConsole(stdout: KNodeWritable, stderr: KNodeWritable): KNodeConsoleModule {
        calls.add("createConsole")
        return this
    }
}

@JestSuite("ConsoleJsDelegation")
val consoleJsDelegationSuite = jestSuite("ConsoleJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("ConsoleJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            KNodeConsole.dir(mapOf("a" to 1))
            KNodeConsole.table(listOf(mapOf("k" to "v")))
            KNodeConsole.groupEnd()

            KNodeModuleRegistry.registerProvider(KNodeConsoleModuleProvider)
            KNodeConsole.groupEnd()

            val fake = FakeConsoleModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.CONSOLE, fake)
            val sink = FakeConsoleWritable()
            KNodeConsole.log("1")
            KNodeConsole.info("2")
            KNodeConsole.warn("3")
            KNodeConsole.error("4")
            KNodeConsole.debug("5")
            KNodeConsole.trace("6")
            KNodeConsole.assert(true, "7")
            KNodeConsole.time("t")
            KNodeConsole.timeLog("t")
            KNodeConsole.timeEnd("t")
            KNodeConsole.count("c")
            KNodeConsole.countReset("c")
            KNodeConsole.group("g")
            KNodeConsole.groupEnd()
            KNodeConsole.clear()
            expect(KNodeConsole.createConsole(sink, sink)).toBe(fake)
            expect(fake.calls).toEqual(
                listOf(
                    "log", "info", "warn", "error", "debug", "trace", "assert",
                    "time", "timeLog", "timeEnd", "count", "countReset",
                    "group", "groupEnd", "clear", "createConsole"
                )
            )
        }
    }
}
