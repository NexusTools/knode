package com.nexustools.knode.modules.stream

import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeStreamModule : KNodeStreamModule {
    val calls = mutableListOf<String>()
    override fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions): KNodeReadable {
        calls.add("readableFromBytes")
        return DefaultStreamModule.readableFromBytes(bytes, options)
    }
    override fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions): KNodeReadable {
        calls.add("readableFromBuffer")
        return DefaultStreamModule.readableFromBuffer(buffer, options)
    }
    override fun createMemoryWritable(options: KNodeStreamOptions, onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)?): KNodeWritable {
        calls.add("createMemoryWritable")
        return DefaultStreamModule.createMemoryWritable(options, onCommit)
    }
    override fun nullSink(options: KNodeStreamOptions): KNodeWritable {
        calls.add("nullSink")
        return DefaultStreamModule.nullSink(options)
    }
    override fun createPassThrough(options: KNodeStreamOptions): KNodeDuplex {
        calls.add("createPassThrough")
        return DefaultStreamModule.createPassThrough(options)
    }
    override fun pipeline(source: KNodeReadable, vararg transforms: KNodeTransform, destination: KNodeWritable): KNodePromise<Unit> {
        calls.add("pipeline")
        return KNodePromise.resolve(Unit)
    }
    override fun finished(stream: KNodeDisposable): KNodePromise<Unit> {
        calls.add("finished")
        return KNodePromise.resolve(Unit)
    }
}

@JestSuite("StreamJsDelegation")
val streamJsDelegationSuite = jestSuite("StreamJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("StreamJsDelegation") {
        it("fallsBackWhenUnregisteredOrSelfAndDelegatesWhenRegistered") {
            expect(KNodeStream.promises).toBe(KNodeStreamPromises)
            val r = KNodeStream.readableFromBytes("hi".encodeToByteArray())
            expect(r.isReadable).toBe(true)

            KNodeModuleRegistry.registerProvider(KNodeStreamModuleProvider)
            val sink = KNodeStream.nullSink()
            expect(sink.isWritable).toBe(true)

            val fake = FakeStreamModule()
            KNodeModuleRegistry.registerInstance(KNodeModuleId.STREAM, fake)
            val src = KNodeStream.readableFromBytes(byteArrayOf(1))
            KNodeStream.readableFromBuffer(KNodeBuffer.EMPTY)
            KNodeStream.createMemoryWritable()
            val dst = KNodeStream.nullSink()
            KNodeStream.createPassThrough()
            KNodeStream.pipeline(src, destination = dst)
            KNodeStream.finished(dst)
            expect(fake.calls).toEqual(
                listOf(
                    "readableFromBytes", "readableFromBuffer", "createMemoryWritable",
                    "nullSink", "createPassThrough", "pipeline", "finished"
                )
            )
        }
    }
}
