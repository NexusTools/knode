package com.nexustools.knode.modules.stream

import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:stream` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultStreamModule].
 */
actual object KNodeStream : KNodeStreamModule {
    actual val promises: KNodeStreamPromises
        get() = KNodeStreamPromises

    private fun target(): KNodeStreamModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.STREAM)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.STREAM)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeStreamModule
        } else {
            DefaultStreamModule
        }
    }

    override fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions): KNodeReadable =
        target().readableFromBytes(bytes, options)

    override fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions): KNodeReadable =
        target().readableFromBuffer(buffer, options)

    override fun createMemoryWritable(
        options: KNodeStreamOptions,
        onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)?
    ): KNodeWritable = target().createMemoryWritable(options, onCommit)

    override fun nullSink(options: KNodeStreamOptions): KNodeWritable =
        target().nullSink(options)

    override fun createPassThrough(options: KNodeStreamOptions): KNodeDuplex =
        target().createPassThrough(options)

    override fun pipeline(
        source: KNodeReadable,
        vararg transforms: KNodeTransform,
        destination: KNodeWritable
    ): KNodePromise<Unit> = target().pipeline(source, *transforms, destination = destination)

    override fun finished(stream: KNodeDisposable): KNodePromise<Unit> =
        target().finished(stream)
}
