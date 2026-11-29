package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import java.nio.ByteBuffer
import java.nio.channels.AsynchronousFileChannel
import java.nio.channels.CompletionHandler
import java.nio.file.OpenOption
import java.nio.file.Path

/**
 * JDK 11+ [AsynchronousFileChannel] async I/O helper isolated in `jvmOnlyMain`
 * so `jvmSharedMain` remains compatible with Android API 24+.
 */
object KNodeJvmAsyncFileChannelSupport {
    fun open(path: Path, vararg options: OpenOption): AsynchronousFileChannel =
        AsynchronousFileChannel.open(path, *options)

    fun readAsync(
        channel: AsynchronousFileChannel,
        position: Long,
        length: Int,
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<KNodeBuffer> {
        val resolvers = KNodePromise.withResolvers<KNodeBuffer>(eventLoop)
        val nio = ByteBuffer.allocate(length.coerceAtLeast(0))
        eventLoop.addRef()
        channel.read(nio, position, Unit, object : CompletionHandler<Int, Unit> {
            override fun completed(result: Int, attachment: Unit) {
                val out = if (result <= 0) {
                    KNodeBuffer.EMPTY
                } else {
                    nio.flip()
                    KNodeJvmIoSupport.fromNioByteBuffer(nio)
                }
                eventLoop.dispatchCallback {
                    try {
                        resolvers.resolve(out)
                    } finally {
                        eventLoop.removeRef()
                    }
                }
                eventLoop.hook.wakeUp()
            }

            override fun failed(exc: Throwable, attachment: Unit) {
                val wrapped = KNodeSystemException(
                    code = "EIO",
                    errno = -5,
                    syscall = "read",
                    message = exc.message ?: "AsynchronousFileChannel.read failed",
                    cause = exc
                )
                eventLoop.dispatchCallback {
                    try {
                        resolvers.reject(wrapped)
                    } finally {
                        eventLoop.removeRef()
                    }
                }
                eventLoop.hook.wakeUp()
            }
        })
        return resolvers.promise
    }

    fun writeAsync(
        channel: AsynchronousFileChannel,
        position: Long,
        buffer: KNodeBuffer,
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<Int> {
        val resolvers = KNodePromise.withResolvers<Int>(eventLoop)
        val nio = KNodeJvmIoSupport.toNioByteBuffer(buffer)
        eventLoop.addRef()
        channel.write(nio, position, Unit, object : CompletionHandler<Int, Unit> {
            override fun completed(result: Int, attachment: Unit) {
                eventLoop.dispatchCallback {
                    try {
                        resolvers.resolve(result)
                    } finally {
                        eventLoop.removeRef()
                    }
                }
                eventLoop.hook.wakeUp()
            }

            override fun failed(exc: Throwable, attachment: Unit) {
                val wrapped = KNodeSystemException(
                    code = "EIO",
                    errno = -5,
                    syscall = "write",
                    message = exc.message ?: "AsynchronousFileChannel.write failed",
                    cause = exc
                )
                eventLoop.dispatchCallback {
                    try {
                        resolvers.reject(wrapped)
                    } finally {
                        eventLoop.removeRef()
                    }
                }
                eventLoop.hook.wakeUp()
            }
        })
        return resolvers.promise
    }
}
