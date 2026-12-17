package com.nexustools.knode.modules.stream

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js-compatible [KNodeReadable] base stream with push/pull buffering,
 * backpressure, pause/resume, and `pipe` flow control.
 */
open class Readable(
    protected val options: KNodeStreamOptions = KNodeStreamOptions()
) : KNodeEventEmitter(), KNodeReadable {
    private val state = ReadableState(
        emitter = this,
        options = options,
        onDemandRead = { size -> constructRead(size) }
    )
    private var closeEmitted = false

    override val isReadable: Boolean
        get() = state.isReadable

    override val isPaused: Boolean
        get() = state.isPaused

    override val isEnded: Boolean
        get() = state.isEnded

    override val bytesRead: Long
        get() = state.bytesRead

    override var byteOrder: KNodeByteOrder
        get() = state.byteOrder
        set(value) {
            state.byteOrder = value
        }

    override val isDisposed: Boolean
        get() = state.isDisposed

    protected open fun constructRead(size: Int) {}

    fun push(chunk: KNodeBuffer?): Boolean = state.push(chunk)

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = state.read(maxBytes)

    override fun readAll(): KNodePromise<KNodeBuffer> = state.readAll(this)

    override fun pause(): KNodeReadable {
        state.pause()
        return this
    }

    override fun resume(): KNodeReadable {
        state.resume()
        return this
    }

    override fun unshift(buffer: KNodeBuffer) {
        state.unshift(buffer)
    }

    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
        state.pipe(this, destination, endDestination)

    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable = state.onData(listener)

    override fun onEnd(listener: () -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "end", KNodeEventListener { listener() })

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "error", KNodeEventListener { args ->
            val err = args.firstOrNull() as? Throwable ?: return@KNodeEventListener
            listener(err)
        })

    override fun onClose(listener: () -> Unit): KNodeDisposable =
        StreamListenerHandle(this, "close", KNodeEventListener { listener() })

    fun destroy(error: Throwable? = null): Readable {
        try {
            if (error != null) state.fail(error)
        } finally {
            dispose()
        }
        return this
    }

    protected fun failQuietlyIfUnhandled(error: Throwable) {
        try {
            state.fail(error, emitOnlyIfListened = true)
        } finally {
            dispose()
        }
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
