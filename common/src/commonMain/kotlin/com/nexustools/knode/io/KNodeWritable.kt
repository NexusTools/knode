package com.nexustools.knode.io

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.promise.KNodePromise

/**
 * Base asynchronous writable stream contract used by process stdio, file streams, sockets, and extensions.
 */
interface KNodeWritable : KNodeDisposable {
    val isWritable: Boolean
    val isFinished: Boolean
    val bytesWritten: Long
    var highWaterMark: Int
    var byteOrder: KNodeByteOrder

    fun write(buffer: KNodeBuffer): Boolean

    fun write(
        bytes: ByteArray,
        offset: Int = 0,
        length: Int = bytes.size - offset
    ): Boolean = write(KNodeBuffer.wrap(bytes, offset, length))

    fun write(
        text: String,
        encoding: KNodeBufferEncoding = KNodeBufferEncoding.UTF8
    ): Boolean = write(KNodeBuffer.from(text, encoding))

    fun flush(): KNodePromise<Unit>
    fun end(finalBuffer: KNodeBuffer? = null): KNodePromise<Unit>

    fun onDrain(listener: () -> Unit): KNodeDisposable
    fun onFinish(listener: () -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable

    fun close(): KNodePromise<Unit>
}
