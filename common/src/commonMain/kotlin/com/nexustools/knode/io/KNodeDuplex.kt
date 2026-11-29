package com.nexustools.knode.io

import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.promise.KNodePromise

/**
 * Bidirectional stream combining [KNodeReadable] and [KNodeWritable].
 */
interface KNodeDuplex : KNodeReadable, KNodeWritable {
    override var byteOrder: KNodeByteOrder
    val allowHalfOpen: Boolean
        get() = true

    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    override fun onClose(listener: () -> Unit): KNodeDisposable
    override fun close(): KNodePromise<Unit>
}
