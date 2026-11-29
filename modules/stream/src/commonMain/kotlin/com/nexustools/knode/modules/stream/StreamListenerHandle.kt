package com.nexustools.knode.modules.stream

import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.io.KNodeDisposable

/**
 * [KNodeDisposable] handle wrapping a [KNodeEventEmitter] listener registration.
 */
internal class StreamListenerHandle(
    private val emitter: KNodeEventEmitter,
    private val event: String,
    private val listener: KNodeEventListener
) : KNodeDisposable {
    private var disposedFlag = false

    init {
        emitter.addListener(event, listener)
    }

    override val isDisposed: Boolean
        get() = disposedFlag

    override fun dispose() {
        if (!disposedFlag) {
            disposedFlag = true
            emitter.removeListener(event, listener)
        }
    }
}
