package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Pure in-memory/async stream implementation for `node:stream` on browser targets.
 */
class WebStreamModule : KNodeStreamModule {
    override fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions): KNodeReadable =
        WebMemoryReadable(KNodeBuffer.wrap(bytes))

    override fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions): KNodeReadable =
        WebMemoryReadable(buffer)

    override fun createMemoryWritable(
        options: KNodeStreamOptions,
        onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)?
    ): KNodeWritable = WebMemoryWritable(options.highWaterMark, onCommit)

    override fun nullSink(options: KNodeStreamOptions): KNodeWritable =
        WebMemoryWritable(options.highWaterMark, onCommit = null)

    override fun createPassThrough(options: KNodeStreamOptions): KNodeDuplex =
        WebPassThroughDuplex(options.highWaterMark)

    override fun pipeline(
        source: KNodeReadable,
        vararg transforms: KNodeTransform,
        destination: KNodeWritable
    ): KNodePromise<Unit> {
        var current: KNodeReadable = source
        val promises = mutableListOf<KNodePromise<Long>>()
        for (transform in transforms) {
            promises.add(current.pipe(transform, endDestination = true))
            current = transform
        }
        promises.add(current.pipe(destination, endDestination = true))
        return KNodePromise.all(promises).then { Unit }
    }

    override fun finished(stream: KNodeDisposable): KNodePromise<Unit> {
        if (stream.isDisposed) return KNodePromise.resolve(Unit)
        val resolvers = KNodePromise.withResolvers<Unit>(WebHelpers.activeEventLoop())
        var settled = false
        var d1: KNodeDisposable? = null
        var d2: KNodeDisposable? = null
        var d3: KNodeDisposable? = null
        fun ok() {
            if (!settled) {
                settled = true
                d1?.dispose(); d2?.dispose(); d3?.dispose()
                resolvers.resolve(Unit)
            }
        }
        fun fail(err: Throwable) {
            if (!settled) {
                settled = true
                d1?.dispose(); d2?.dispose(); d3?.dispose()
                resolvers.reject(err)
            }
        }
        when (stream) {
            is KNodeReadable -> {
                if (stream.isEnded) return KNodePromise.resolve(Unit)
                d1 = stream.onEnd(::ok)
                d2 = stream.onClose(::ok)
                d3 = stream.onError(::fail)
            }
            is KNodeWritable -> {
                if (stream.isFinished) return KNodePromise.resolve(Unit)
                d1 = stream.onFinish(::ok)
                d2 = stream.onClose(::ok)
                d3 = stream.onError(::fail)
            }
            else -> return KNodePromise.resolve(Unit)
        }
        return resolvers.promise
    }
}
