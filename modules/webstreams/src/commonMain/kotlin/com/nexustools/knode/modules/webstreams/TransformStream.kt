package com.nexustools.knode.modules.webstreams

import com.nexustools.knode.api.KNodeWebQueuingStrategy
import com.nexustools.knode.api.KNodeWebReadableSource
import com.nexustools.knode.api.KNodeWebReadableStream
import com.nexustools.knode.api.KNodeWebTransformStream
import com.nexustools.knode.api.KNodeWebTransformer
import com.nexustools.knode.api.KNodeWebWritableSink
import com.nexustools.knode.api.KNodeWebWritableStream
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.promise.KNodePromiseResolvers

/**
 * WHATWG-compliant `TransformStream` connecting a writable sink and readable source
 * through optional `start`, `transform`, and `flush` transformer hooks.
 */
class TransformStream(
    private val transformer: KNodeWebTransformer? = null,
    writableStrategy: KNodeWebQueuingStrategy = CountQueuingStrategy(1),
    readableStrategy: KNodeWebQueuingStrategy = CountQueuingStrategy(0),
    private val eventLoop: KNodeEventLoop = KNodeEventLoop.current()
) : KNodeWebTransformStream {
    private val startResolvers: KNodePromiseResolvers<Unit> = KNodePromise.withResolvers(eventLoop)
    private val internalReadable: ReadableStream
    private val internalWritable: WritableStream

    override val readable: KNodeWebReadableStream
        get() = internalReadable

    override val writable: KNodeWebWritableStream
        get() = internalWritable

    init {
        internalReadable = ReadableStream(
            underlyingSource = object : KNodeWebReadableSource {
                override fun start(
                    enqueue: (KNodeBuffer) -> Unit,
                    close: () -> Unit,
                    error: (Throwable) -> Unit
                ): KNodePromise<Unit> {
                    return startResolvers.promise
                }

                override fun cancel(reason: Throwable?): KNodePromise<Unit> {
                    val cancelErr = reason ?: KNodeException("TransformStream readable side canceled", code = "ERR_STREAM_CANCELED")
                    internalWritable.errorInternal(cancelErr)
                    return KNodePromise.resolve(Unit, eventLoop)
                }
            },
            queuingStrategy = readableStrategy,
            eventLoop = eventLoop
        )

        internalWritable = WritableStream(
            underlyingSink = object : KNodeWebWritableSink {
                override fun start(): KNodePromise<Unit> = startResolvers.promise

                override fun write(chunk: KNodeBuffer): KNodePromise<Unit>? {
                    val xform = transformer ?: run {
                        internalReadable.enqueue(chunk)
                        return null
                    }
                    return try {
                        xform.transform(chunk) { outChunk ->
                            internalReadable.enqueue(outChunk)
                        }
                    } catch (t: Throwable) {
                        internalReadable.error(t)
                        KNodePromise.reject(t, eventLoop)
                    }
                }

                override fun close(): KNodePromise<Unit>? {
                    val xform = transformer
                    val flushPromise = if (xform != null) {
                        try {
                            xform.flush { outChunk ->
                                internalReadable.enqueue(outChunk)
                            }
                        } catch (t: Throwable) {
                            internalReadable.error(t)
                            return KNodePromise.reject(t, eventLoop)
                        }
                    } else {
                        null
                    }
                    return if (flushPromise != null) {
                        flushPromise.then(
                            onFulfilled = {
                                internalReadable.close()
                            },
                            onRejected = { err ->
                                internalReadable.error(err)
                                throw err
                            }
                        )
                    } else {
                        internalReadable.close()
                        null
                    }
                }

                override fun abort(reason: Throwable?): KNodePromise<Unit>? {
                    internalReadable.error(reason ?: KNodeException("TransformStream aborted", code = "ABORT_ERR"))
                    return null
                }
            },
            queuingStrategy = writableStrategy,
            eventLoop = eventLoop
        )

        eventLoop.withCurrent {
            val startPromise = try {
                transformer?.start { outChunk ->
                    internalReadable.enqueue(outChunk)
                }
            } catch (t: Throwable) {
                internalReadable.error(t)
                startResolvers.reject(t)
                null
            }
            if (startPromise != null) {
                startPromise.then(
                    onFulfilled = { startResolvers.resolve(Unit) },
                    onRejected = { err ->
                        internalReadable.error(err)
                        startResolvers.reject(err)
                    }
                )
            } else if (startResolvers.promise.state.name == "PENDING") {
                startResolvers.resolve(Unit)
            }
        }
    }
}
