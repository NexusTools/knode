package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions
import com.nexustools.knode.modules.stream.Readable
import com.nexustools.knode.modules.stream.Writable
import com.nexustools.knode.promise.KNodePromise

/**
 * Adapters bridging synchronous [ByteBuffer], [ReadableByteBuffer], and [WritableByteBuffer]
 * with asynchronous [KNodeReadable] and [KNodeWritable] streams.
 */
object BinaryBufferStreamAdapter {

    /**
     * Exposes remaining bytes of [buffer] (`[position, limit)`) as a zero-copy [Readable] stream.
     */
    fun toReadable(
        buffer: ByteBuffer,
        chunkSize: Int = 65536,
        options: KNodeStreamOptions = KNodeStreamOptions()
    ): Readable = toReadable(
        reader = ReadableByteBuffer(buffer, buffer.position, buffer.byteOrder),
        chunkSize = chunkSize,
        options = options
    )

    /**
     * Exposes a raw [bytes] array as a zero-copy [Readable] stream.
     */
    fun toReadable(
        bytes: ByteArray,
        byteOrder: ByteOrder = ByteOrder.LITTLE_ENDIAN,
        chunkSize: Int = 65536,
        options: KNodeStreamOptions = KNodeStreamOptions()
    ): Readable = toReadable(
        reader = ReadableByteBuffer(bytes, byteOrder),
        chunkSize = chunkSize,
        options = options
    )

    /**
     * Exposes [reader] as an asynchronous [Readable] stream consuming chunks via zero-copy slices.
     */
    fun toReadable(
        reader: ReadableByteBuffer,
        chunkSize: Int = 65536,
        options: KNodeStreamOptions = KNodeStreamOptions()
    ): Readable = ByteBufferReadableStream(
        reader = reader,
        defaultChunkSize = chunkSize.coerceAtLeast(1),
        options = options
    )

    /**
     * Creates a [Writable] stream that appends incoming [KNodeBuffer] chunks directly into [writer].
     */
    fun toWritable(
        writer: WritableByteBuffer,
        options: KNodeStreamOptions = KNodeStreamOptions()
    ): Writable = ByteBufferWritableStream(
        writer = writer,
        options = options
    )

    /**
     * Creates a [Writable] stream that writes incoming chunks into [buffer] starting at its current position,
     * expanding [buffer] capacity automatically if needed.
     */
    fun toWritable(
        buffer: ByteBuffer,
        options: KNodeStreamOptions = KNodeStreamOptions()
    ): Writable = DirectByteBufferWritableStream(
        buffer = buffer,
        options = options
    )

    /**
     * Asynchronously reads all remaining bytes from [readable] into a zero-copy [ByteBuffer].
     */
    fun readAllByteBufferPromise(
        readable: KNodeReadable,
        byteOrder: ByteOrder = ByteOrder.fromKNodeByteOrder(readable.byteOrder)
    ): KNodePromise<ByteBuffer> = readable.readAll().then { buf ->
        ByteBuffer.wrap(buf, byteOrder)
    }

    /**
     * Asynchronously reads all remaining bytes from [readable] into a [ReadableByteBuffer].
     */
    fun readAllReaderPromise(
        readable: KNodeReadable,
        byteOrder: ByteOrder = ByteOrder.fromKNodeByteOrder(readable.byteOrder)
    ): KNodePromise<ReadableByteBuffer> = readAllByteBufferPromise(readable, byteOrder).then { buf ->
        ReadableByteBuffer(buf, 0, byteOrder)
    }

    /**
     * Suspends until all remaining bytes from [readable] are read into a zero-copy [ByteBuffer].
     */
    suspend fun readAllByteBuffer(
        readable: KNodeReadable,
        byteOrder: ByteOrder = ByteOrder.fromKNodeByteOrder(readable.byteOrder)
    ): ByteBuffer = readAllByteBufferPromise(readable, byteOrder).await()

    /**
     * Suspends until all remaining bytes from [readable] are read into a [ReadableByteBuffer].
     */
    suspend fun readAllReader(
        readable: KNodeReadable,
        byteOrder: ByteOrder = ByteOrder.fromKNodeByteOrder(readable.byteOrder)
    ): ReadableByteBuffer = readAllReaderPromise(readable, byteOrder).await()

    /**
     * Writes remaining bytes of [buffer] zero-copy to [writable], optionally ending and flushing [writable].
     */
    fun writeByteBufferPromise(
        writable: KNodeWritable,
        buffer: ByteBuffer,
        endStream: Boolean = false
    ): KNodePromise<Unit> {
        val slice = buffer.remainingToKNodeBuffer()
        buffer.position = buffer.limit
        return if (endStream) {
            writable.end(slice)
        } else {
            if (slice.length > 0) {
                writable.write(slice)
            }
            writable.flush()
        }
    }

    /**
     * Suspends while writing remaining bytes of [buffer] zero-copy to [writable].
     */
    suspend fun writeByteBuffer(
        writable: KNodeWritable,
        buffer: ByteBuffer,
        endStream: Boolean = false
    ) {
        writeByteBufferPromise(writable, buffer, endStream).await()
    }

    /**
     * Writes all bytes accumulated in [writer] zero-copy to [writable].
     */
    fun writeFromPromise(
        writable: KNodeWritable,
        writer: WritableByteBuffer,
        endStream: Boolean = false
    ): KNodePromise<Unit> {
        val knodeBuf = writer.toKNodeBuffer()
        return if (endStream) {
            writable.end(knodeBuf)
        } else {
            if (knodeBuf.length > 0) {
                writable.write(knodeBuf)
            }
            writable.flush()
        }
    }

    /**
     * Suspends while writing all bytes accumulated in [writer] zero-copy to [writable].
     */
    suspend fun writeFrom(
        writable: KNodeWritable,
        writer: WritableByteBuffer,
        endStream: Boolean = false
    ) {
        writeFromPromise(writable, writer, endStream).await()
    }

    private class ByteBufferReadableStream(
        private val reader: ReadableByteBuffer,
        private val defaultChunkSize: Int,
        options: KNodeStreamOptions
    ) : Readable(options) {
        init {
            byteOrder = reader.byteOrder.toKNodeByteOrder()
        }

        override fun constructRead(size: Int) {
            if (!reader.hasRemaining) {
                push(null)
                return
            }
            val requested = if (size > 0) minOf(size, defaultChunkSize) else defaultChunkSize
            val count = minOf(requested, reader.remaining)
            val chunk = reader.nextKNodeBuffer(count)
            push(chunk)
            if (!reader.hasRemaining) {
                push(null)
            }
        }
    }

    private class ByteBufferWritableStream(
        private val writer: WritableByteBuffer,
        options: KNodeStreamOptions
    ) : Writable(options) {
        init {
            byteOrder = writer.byteOrder.toKNodeByteOrder()
        }

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            writer.write(chunk)
            return KNodePromise.resolve(Unit, KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default)
        }
    }

    private class DirectByteBufferWritableStream(
        private val buffer: ByteBuffer,
        options: KNodeStreamOptions
    ) : Writable(options) {
        init {
            byteOrder = buffer.byteOrder.toKNodeByteOrder()
        }

        override fun writeChunk(chunk: KNodeBuffer): KNodePromise<Unit> {
            if (chunk.length > 0) {
                val requiredLimit = buffer.position + chunk.length
                if (requiredLimit > buffer.capacity) {
                    buffer.ensureCapacity(requiredLimit)
                }
                if (requiredLimit > buffer.limit) {
                    buffer.limit = requiredLimit
                }
                buffer.put(chunk.backing, chunk.byteOffset, chunk.length)
            }
            return KNodePromise.resolve(Unit, KNodeEventLoop.currentOrNull() ?: KNodeEventLoop.default)
        }
    }
}
