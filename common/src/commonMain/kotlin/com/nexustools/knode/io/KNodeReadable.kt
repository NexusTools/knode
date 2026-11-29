package com.nexustools.knode.io

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.promise.KNodePromise

/**
 * Base asynchronous readable stream contract used by process stdio, file streams, sockets, and extensions.
 */
interface KNodeReadable : KNodeDisposable {
    val isReadable: Boolean
    val isPaused: Boolean
    val isEnded: Boolean
    val bytesRead: Long
    var byteOrder: KNodeByteOrder

    fun read(maxBytes: Int = 65536): KNodePromise<KNodeBuffer?>
    fun readAll(): KNodePromise<KNodeBuffer>
    fun pause(): KNodeReadable
    fun resume(): KNodeReadable
    fun unshift(buffer: KNodeBuffer)
    fun pipe(destination: KNodeWritable, endDestination: Boolean = true): KNodePromise<Long>

    fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable
    fun onEnd(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable

    fun close(): KNodePromise<Unit>
}
