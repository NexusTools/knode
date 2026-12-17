package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible [KNodeTransform] stream transforming written chunks before pushing them
 * to the readable output queue.
 */
open class Transform(
    options: KNodeStreamOptions = KNodeStreamOptions()
) : Duplex(options, allowHalfOpen = true), KNodeTransform {
    override fun transform(chunk: KNodeBuffer): KNodePromise<KNodeBuffer?> =
        KNodePromise.resolve(chunk, KNodeEventLoop.current())

    override fun flushTransform(): KNodePromise<KNodeBuffer?> =
        KNodePromise.resolve(null, KNodeEventLoop.current())

    override fun fail(error: Throwable): KNodeTransform =
        destroyStream(error) as Transform

    override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> =
        transform(chunk).then { transformed ->
            if (transformed != null && transformed.length > 0) {
                push(transformed)
            }
            Unit
        }

    override fun finalWrite(): KNodePromise<Unit> =
        flushTransform().then { flushed ->
            if (flushed != null && flushed.length > 0) {
                push(flushed)
            }
            push(null)
            Unit
        }
}
