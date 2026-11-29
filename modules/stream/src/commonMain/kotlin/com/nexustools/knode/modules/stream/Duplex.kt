package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible [KNodeDuplex] bidirectional stream combining [ReadableState] and [WritableState].
 */
open class Duplex(
    protected val options: KNodeStreamOptions = KNodeStreamOptions(),
    override val allowHalfOpen: Boolean = true
) : KNodeEventEmitter(), KNodeDuplex {
    private val readableState = ReadableState(
        emitter = this,
        options = options,
        onDemandRead = { size -> constructRead(size) }
    )
    private val writableState = WritableState(
        emitter = this,
        options = options,
        chunkCommitter = { chunk -> writeChunk(chunk) },
        finalizer = { finalWrite() }
    )
    private var closeEmitted = false

    override val isReadable: Boolean
        get() = readableState.isReadable

    override val isPaused: Boolean
        get() = readableState.isPaused

    override val isEnded: Boolean
        get() = readableState.isEnded

    override val bytesRead: Long
        get() = readableState.bytesRead

    override val isWritable: Boolean
        get() = writableState.isWritable

    override val isFinished: Boolean
        get() = writableState.isFinished

    override val bytesWritten: Long
        get() = writableState.bytesWritten

    override var highWaterMark: Int
        get() = writableState.highWaterMark
        set(value) {
            writableState.highWaterMark = value
        }

    override var byteOrder: KNodeByteOrder
        get() = readableState.byteOrder
        set(value) {
            readableState.byteOrder = value
            writableState.byteOrder = value
        }

    override val isDisposed: Boolean
        get() = readableState.isDisposed && writableState.isDisposed

    protected open fun constructRead(size: Int) {}

    protected open fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> = KNodePromise.resolve(Unit)

    protected open fun finalWrite(): KNodePromise<Unit> {
        if (!allowHalfOpen) push(null)
        return KNodePromise.resolve(Unit)
    }

    fun push(chunk: KNodeBuffer?): Boolean = readableState.push(chunk)

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = readableState.read(maxBytes)

    override fun readAll(): KNodePromise<KNodeBuffer> = readableState.readAll(this)

    override fun pause(): Duplex {
        readableState.pause()
        return this
    }

    override fun resume(): Duplex {
        readableState.resume()
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        readableState.unshift(buffer)
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
        readableState.pipe(this, destination, endDestination)

    override fun write(buffer: KNodeBuffer): Boolean = writableState.write(buffer)

    override fun write(text: String, encoding: KNodeBufferEncoding): Boolean =
        write(KNodeBuffer.from(text, encoding))

    override fun flush(): KNodePromise<Unit> = writableState.flush()

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> =
        writableState.end(finalBuffer).then {
            if (options.autoDestroy && readableState.isEnded && !isDisposed) {
                dispose()
            }
        }

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = readableState.onData(listener)

    override fun onEnd(listener: () -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "end", KNodeEventListener { listener() })

    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "drain", KNodeEventListener { listener() })

    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "finish", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "close", KNodeEventListener { listener() })

    fun destroyStream(error: Throwable? = null): Duplex {
        if (error != null) {
            readableState.fail(error)
            writableState.fail(error)
        }
        dispose()
        return this
    }

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        val wasDisposed = isDisposed
        readableState.markDisposed()
        writableState.markDisposed()
        if (!wasDisposed && !closeEmitted && options.emitClose) {
            closeEmitted = true
            emit("close")
        }
    }
}
