package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible [KNodeWritable] base stream with serialized chunk writes,
 * highWaterMark backpressure, `drain`, and `finish` signaling.
 */
open class Writable(
    protected val options: KNodeStreamOptions = KNodeStreamOptions()
) : KNodeEventEmitter(), KNodeWritable {
    private val state = WritableState(
        emitter = this,
        options = options,
        chunkCommitter = { chunk -> writeChunk(chunk) },
        finalizer = { finalWrite() }
    )
    private var closeEmitted = false

    override val isWritable: Boolean
        get() = state.isWritable

    override val isFinished: Boolean
        get() = state.isFinished

    override val bytesWritten: Long
        get() = state.bytesWritten

    override var highWaterMark: Int
        get() = state.highWaterMark
        set(value) {
            state.highWaterMark = value
        }

    override var byteOrder: KNodeByteOrder
        get() = state.byteOrder
        set(value) {
            state.byteOrder = value
        }

    override val isDisposed: Boolean
        get() = state.isDisposed

    protected open fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> =
        KNodePromise.resolve(Unit, KNodeEventLoop.current())

    protected open fun finalWrite(): KNodePromise<Unit> =
        KNodePromise.resolve(Unit, KNodeEventLoop.current())

    override fun write(buffer: KNodeBuffer): Boolean = state.write(buffer)

    override fun write(text: String, encoding: KNodeBufferEncoding): Boolean =
        write(KNodeBuffer.from(text, encoding))

    override fun flush(): KNodePromise<Unit> = state.flush()

    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> =
        state.end(finalBuffer).then {
            if (options.autoDestroy && !state.isDisposed) {
                dispose()
            }
        }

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

    fun destroy(error: Throwable? = null): Writable {
        if (error != null) state.fail(error)
        dispose()
        return this
    }

    override fun close(): KNodePromise<Unit> {
        dispose()
        return KNodePromise.resolve(Unit)
    }

    override fun dispose() {
        val already = state.isDisposed
        state.markDisposed()
        if (!already && !closeEmitted && options.emitClose) {
            closeEmitted = true
            emit("close")
        }
    }
}
