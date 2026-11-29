package com.nexustools.knode.api

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:stream` module contract for constructing and orchestrating streams.
 */
interface KNodeStreamModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.STREAM

    fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions = KNodeStreamOptions()): KNodeReadable
    fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions = KNodeStreamOptions()): KNodeReadable
    fun createMemoryWritable(options: KNodeStreamOptions = KNodeStreamOptions(), onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)? = null): KNodeWritable
    fun nullSink(options: KNodeStreamOptions = KNodeStreamOptions()): KNodeWritable
    fun createPassThrough(options: KNodeStreamOptions = KNodeStreamOptions()): KNodeDuplex
    fun pipeline(source: KNodeReadable, vararg transforms: KNodeTransform, destination: KNodeWritable): KNodePromise<Unit>
    fun finished(stream: KNodeDisposable): KNodePromise<Unit>
}
