package com.nexustools.knode.modules.stream

import com.nexustools.knode.api.KNodeStreamModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeTransform
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Built-in `node:stream` module implementation supporting `Readable`, `Writable`,
 * `Duplex`, `Transform`, `PassThrough`, `pipeline`, `finished`, and `stream/promises`.
 */
object KNodeStream : KNodeStreamModule {
    val promises: KNodeStreamPromises
        get() = KNodeStreamPromises

    override fun readableFromBytes(bytes: ByteArray, options: KNodeStreamOptions): KNodeReadable =
        readableFromBuffer(KNodeBuffer.from(bytes), options)

    override fun readableFromBuffer(buffer: KNodeBuffer, options: KNodeStreamOptions): KNodeReadable {
        val stream = Readable(options)
        if (buffer.length > 0) {
            stream.push(buffer)
        }
        stream.push(null)
        return stream
    }

    override fun createMemoryWritable(
        options: KNodeStreamOptions,
        onCommit: ((KNodeBuffer) -> KNodePromise<Unit>)?
    ): KNodeWritable = object : Writable(options) {
        private val collected = mutableListOf<KNodeBuffer>()

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            collected.add(chunk)
            return KNodePromise.resolve(Unit)
        }

        override fun finalWrite(): KNodePromise<Unit> {
            val all = if (collected.isEmpty()) KNodeBuffer.EMPTY else KNodeBuffer.concat(collected)
            collected.clear()
            return onCommit?.invoke(all) ?: KNodePromise.resolve(Unit)
        }
    }

    override fun nullSink(options: KNodeStreamOptions): KNodeWritable = Writable(options)

    override fun createPassThrough(options: KNodeStreamOptions): KNodeDuplex = PassThrough(options)

    override fun pipeline(
        source: KNodeReadable,
        vararg transforms: KNodeTransform,
        destination: KNodeWritable
    ): KNodePromise<Unit> {
        val loop = KNodeEventLoop.current()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        val stages = buildList<KNodeDisposable> {
            add(source)
            addAll(transforms)
            add(destination)
        }
        val subscriptions = mutableListOf<KNodeDisposable>()
        var settled = false

        fun cleanupSubscriptions() {
            for (d in subscriptions) d.dispose()
            subscriptions.clear()
        }

        fun destroyStage(stage: KNodeDisposable, err: Throwable) {
            when (stage) {
                is Readable -> stage.destroy(err)
                is Writable -> stage.destroy(err)
                is Duplex -> stage.destroyStream(err)
                else -> stage.dispose()
            }
        }

        fun failPipeline(err: Throwable, origin: KNodeDisposable?) {
            if (settled) return
            settled = true
            // Destroy all stages while error listeners remain attached so internal error emissions do not throw uncaught.
            for (stage in stages) {
                if (stage !== origin && !stage.isDisposed) {
                    destroyStage(stage, err)
                }
            }
            if (origin != null && !origin.isDisposed) {
                destroyStage(origin, err)
            }
            cleanupSubscriptions()
            resolvers.reject(err)
        }

        subscriptions.add(source.onError { err -> failPipeline(err, source) })
        subscriptions.add(source.onClose {
            if (!settled && !source.isEnded) {
                failPipeline(KNodeException("Premature close", code = "ERR_STREAM_PREMATURE_CLOSE"), source)
            }
        })
        for (transform in transforms) {
            subscriptions.add(transform.onError { err -> failPipeline(err, transform) })
            subscriptions.add(transform.onClose {
                if (!settled && !transform.isEnded) {
                    failPipeline(KNodeException("Premature close", code = "ERR_STREAM_PREMATURE_CLOSE"), transform)
                }
            })
        }
        subscriptions.add(destination.onError { err -> failPipeline(err, destination) })

        var current: KNodeReadable = source
        for (transform in transforms) {
            current.pipe(transform, endDestination = true).catchError { err ->
                failPipeline(err, null)
                0L
            }
            current = transform
        }
        current.pipe(destination, endDestination = true).catchError { err ->
            failPipeline(err, null)
            0L
        }

        finished(destination)
            .then {
                if (!settled) {
                    settled = true
                    cleanupSubscriptions()
                    resolvers.resolve(Unit)
                }
            }
            .catchError { err ->
                failPipeline(err, destination)
            }

        return resolvers.promise
    }

    override fun finished(stream: KNodeDisposable): KNodePromise<Unit> {
        if (stream.isDisposed) {
            return KNodePromise.resolve(Unit)
        }
        if (stream is KNodeWritable && stream.isFinished && stream !is KNodeReadable) {
            return KNodePromise.resolve(Unit)
        }
        if (stream is KNodeReadable && stream.isEnded && (stream !is KNodeWritable || stream.isFinished)) {
            return KNodePromise.resolve(Unit)
        }

        val loop = KNodeEventLoop.current()
        val resolvers = KNodePromise.withResolvers<Unit>(loop)
        var settled = false
        val disposables = mutableListOf<KNodeDisposable>()
        var sawFinish = stream !is KNodeWritable || stream.isFinished
        var sawEnd = stream !is KNodeReadable || stream.isEnded

        fun cleanup() {
            for (d in disposables) d.dispose()
            disposables.clear()
        }

        fun resolveIfDone() {
            if (!settled && sawFinish && sawEnd) {
                settled = true
                cleanup()
                resolvers.resolve(Unit)
            }
        }

        fun fail(err: Throwable) {
            if (!settled) {
                settled = true
                cleanup()
                resolvers.reject(err)
            }
        }

        if (stream is KNodeWritable) {
            disposables.add(stream.onFinish {
                sawFinish = true
                resolveIfDone()
            })
            disposables.add(stream.onError { fail(it) })
            disposables.add(stream.onClose {
                if (!settled) {
                    if (sawFinish && sawEnd) {
                        resolveIfDone()
                    } else if (stream.isFinished) {
                        sawFinish = true
                        resolveIfDone()
                    } else {
                        fail(KNodeException("Premature close", code = "ERR_STREAM_PREMATURE_CLOSE"))
                    }
                }
            })
        }
        if (stream is KNodeReadable) {
            disposables.add(stream.onEnd {
                sawEnd = true
                resolveIfDone()
            })
            disposables.add(stream.onError { fail(it) })
            disposables.add(stream.onClose {
                if (!settled && sawEnd && sawFinish) {
                    resolveIfDone()
                }
            })
        }
        if (stream !is KNodeReadable && stream !is KNodeWritable) {
            resolvers.resolve(Unit)
        }
        return resolvers.promise
    }
}
