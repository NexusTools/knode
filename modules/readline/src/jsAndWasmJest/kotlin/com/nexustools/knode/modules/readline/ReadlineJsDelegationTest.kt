package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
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

private class FakeReadlineReadable : KNodeReadable {
    override val isReadable: Boolean = true
    override val isPaused: Boolean = false
    override val isEnded: Boolean = false
    override val bytesRead: Long = 0L
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false
    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = KNodePromise.resolve(null)
    override fun readAll(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.EMPTY)
    override fun pause(): KNodeReadable = this
    override fun resume(): KNodeReadable = this
    override fun unshift(buffer: KNodeBuffer) {}
    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> = KNodePromise.resolve(0L)
    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onEnd(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

private class FakeReadlineWritable : KNodeWritable {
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

private class FakeReadlineModule : KNodeReadlineModule {
    val calls = mutableListOf<String>()
    override fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface {
        calls.add("createInterface")
        return ReadlineInterface(options, KNodeEventLoop.current())
    }
    override fun clearLine(stream: KNodeWritable, dir: Int): Boolean { calls.add("clearLine"); return true }
    override fun clearScreenDown(stream: KNodeWritable): Boolean { calls.add("clearScreenDown"); return true }
    override fun cursorTo(stream: KNodeWritable, x: Int, y: Int?): Boolean { calls.add("cursorTo"); return true }
    override fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean { calls.add("moveCursor"); return true }
}

@JestSuite("ReadlineJsDelegation")
val readlineJsDelegationSuite = jestSuite("ReadlineJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("ReadlineJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            val readable = FakeReadlineReadable()
            val writable = FakeReadlineWritable()
            expect(KNodeReadline.promises).toBe(ReadlinePromises)
            KNodeReadline.emitKeypressEvents(readable) { _, _ -> }.dispose()
            expect(KNodeReadline.clearLine(writable, 0)).toBe(true)

            KNodeModuleRegistry.registerProvider(KNodeReadlineModuleProvider)
            expect(KNodeReadline.clearScreenDown(writable)).toBe(true)

            val fake = FakeReadlineModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.READLINE, fake)
            KNodeReadline.createInterface(KNodeReadlineOptions(input = readable, output = writable)).close()
            KNodeReadline.clearLine(writable, 1)
            KNodeReadline.clearScreenDown(writable)
            KNodeReadline.cursorTo(writable, 2, 3)
            KNodeReadline.moveCursor(writable, 1, -1)
            expect(fake.calls).toEqual(listOf("createInterface", "clearLine", "clearScreenDown", "cursorTo", "moveCursor"))
        }
    }
}
