package com.nexustools.knode.modules.workerthreads

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.modules.stream.KNodeStream
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeWorkerHandle(override val threadId: Int) : KNodeWorker {
    override val stdin: KNodeWritable? = null
    override val stdout: KNodeReadable = KNodeStream.readableFromBuffer(KNodeBuffer.EMPTY)
    override val stderr: KNodeReadable = KNodeStream.readableFromBuffer(KNodeBuffer.EMPTY)
    override val isDisposed: Boolean = false
    override fun postMessage(value: Any?) {}
    override fun terminate(): KNodePromise<Int> = KNodePromise.resolve(0)
    override fun ref(): KNodeWorker = this
    override fun unref(): KNodeWorker = this
    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onExit(listener: (Int) -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun onOnline(listener: () -> Unit): KNodeDisposable = object : KNodeDisposable { override fun dispose() {} }
    override fun dispose() {}
}

private class FakeWorkerThreadsModule : KNodeWorkerThreadsModule {
    private val fakeChannel = MessageChannel()
    override val isMainThread: Boolean = false
    override val threadId: Int = 42
    override val workerData: Any? = "payload"
    override val parentPort: KNodeMessagePort? = fakeChannel.port1
    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker = FakeWorkerHandle(99)
    override fun createMessageChannel(): KNodeMessageChannel = fakeChannel
}

@JestSuite("WorkerThreadsJsDelegation")
val workerThreadsJsDelegationSuite = jestSuite("WorkerThreadsJsDelegation") {
    afterEach {
        KNodeWorkerThreads.unregisterWorkerEntry("js-test-entry")
        KNodeModuleRegistry.clear()
    }

    describe("WorkerThreadsJsDelegation") {
        it("fallsBackCleanlyWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeWorkerThreads.isNativeBackend()).toBe(false)
            expect(KNodeWorkerThreads.isMainThread).toBe(true)
            expect(KNodeWorkerThreads.threadId).toBe(0)
            expect(KNodeWorkerThreads.workerData).toBeNull()
            expect(KNodeWorkerThreads.parentPort).toBeNull()
            expect(KNodeWorkerThreads.workerStdout).toBeNull()
            expect(KNodeWorkerThreads.workerStderr).toBeNull()
            expect { KNodeWorkerThreads.createWorker("entry.js") }.toThrow(KNodeUnsupportedCapabilityException::class)
            val fallbackCh = KNodeWorkerThreads.createMessageChannel()
            fallbackCh.dispose()

            KNodeWorkerThreads.registerWorkerEntry("js-test-entry") { _, _ -> 0 }
            expect(WorkerEntryRegistry.resolve("js-test-entry") != null).toBe(true)
            KNodeWorkerThreads.unregisterWorkerEntry("js-test-entry")
            expect(WorkerEntryRegistry.resolve("js-test-entry")).toBeNull()

            KNodeModuleRegistry.registerProvider(KNodeWorkerThreadsModuleProvider)
            expect(KNodeWorkerThreads.isMainThread).toBe(true)
            expect(KNodeWorkerThreads.threadId).toBe(0)

            val fake = FakeWorkerThreadsModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.WORKER_THREADS, fake)
            expect(KNodeWorkerThreads.isMainThread).toBe(false)
            expect(KNodeWorkerThreads.threadId).toBe(42)
            expect(KNodeWorkerThreads.workerData).toBe("payload")
            expect(KNodeWorkerThreads.parentPort).toBe(fake.parentPort)
            expect(KNodeWorkerThreads.createWorker("x.js").threadId).toBe(99)
            expect(KNodeWorkerThreads.createMessageChannel()).toBe(fake.createMessageChannel())
        }
    }
}
