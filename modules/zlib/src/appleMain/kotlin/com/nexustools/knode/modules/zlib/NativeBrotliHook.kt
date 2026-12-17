@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.zlib

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.modules.zlib.applecompression.knode_apple_compression_stream_create
import com.nexustools.knode.modules.zlib.applecompression.knode_apple_compression_stream_destroy
import com.nexustools.knode.modules.zlib.applecompression.knode_apple_compression_stream_process
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.size_tVar

internal actual object NativeBrotliHook {
    actual fun compress(input: ByteArray, options: KNodeZlibOptions): ByteArray {
        val session = createCompressSession(options)
        return try {
            session.processChunk(input, finish = true)
        } finally {
            session.close()
        }
    }

    actual fun decompress(input: ByteArray, options: KNodeZlibOptions): ByteArray {
        val session = createDecompressSession(options)
        return try {
            session.processChunk(input, finish = true)
        } finally {
            session.close()
        }
    }

    actual fun createCompressSession(options: KNodeZlibOptions): ZlibStreamSession =
        AppleCompressionSession(encode = true, chunkSize = options.chunkSize)

    actual fun createDecompressSession(options: KNodeZlibOptions): ZlibStreamSession =
        AppleCompressionSession(encode = false, chunkSize = options.chunkSize)

    private class AppleCompressionSession(
        private val encode: Boolean,
        chunkSize: Int
    ) : ZlibStreamSession {
        private var streamPtr: COpaquePointer? = memScoped {
            val ok = alloc<IntVar>()
            val created = knode_apple_compression_stream_create(if (encode) 1 else 0, ok.ptr)
            if (created == null || ok.value == 0) {
                if (created != null) knode_apple_compression_stream_destroy(created)
                throw KNodeSystemException(
                    code = "ERR_ZLIB_CORRUPT",
                    errno = -5,
                    syscall = if (encode) "brotliCompress" else "brotliDecompress",
                    message = "Failed to initialize Apple libcompression Brotli stream"
                )
            }
            created
        }
        private val outChunk = ByteArray(maxOf(4096, chunkSize))
        private var finished = false
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed || finished) return ByteArray(0)
            val handle = streamPtr ?: return ByteArray(0)
            val finalizeFlag = if (finish) 1 else 0
            val result = ArrayList<ByteArray>()
            var totalBytes = 0
            var srcOff = 0
            var srcRem = chunk.size

            fun driveProcess(inBasePtr: kotlinx.cinterop.CPointer<UByteVar>?) {
                memScoped {
                    val srcRemOut = alloc<size_tVar>()
                    val dstRemOut = alloc<size_tVar>()
                    outChunk.usePinned { outPinned ->
                        val dstPtr = outPinned.addressOf(0).reinterpret<UByteVar>()
                        while (true) {
                            val activeSrcPtr = if (srcRem > 0 && inBasePtr != null) {
                                inBasePtr + srcOff
                            } else {
                                null
                            }
                            val status = knode_apple_compression_stream_process(
                                handle,
                                activeSrcPtr,
                                srcRem.toULong(),
                                dstPtr,
                                outChunk.size.toULong(),
                                finalizeFlag,
                                srcRemOut.ptr,
                                dstRemOut.ptr
                            )
                            val dstRem = dstRemOut.value.toInt()
                            val produced = outChunk.size - dstRem
                            if (produced > 0) {
                                result.add(outChunk.copyOf(produced))
                                totalBytes += produced
                            }
                            val nextSrcRem = srcRemOut.value.toInt()
                            srcOff += (srcRem - nextSrcRem)
                            srcRem = nextSrcRem

                            if (status < 0) {
                                throw KNodeSystemException(
                                    code = "ERR_ZLIB_CORRUPT",
                                    errno = -5,
                                    syscall = if (encode) "brotliCompress" else "brotliDecompress",
                                    message = if (encode) "Brotli compression failed" else "Corrupt Brotli stream"
                                )
                            }
                            if (status == 1) {
                                finished = true
                                break
                            }
                            if (dstRem == 0) {
                                continue
                            }
                            if (srcRem == 0) {
                                if (finish && !encode) {
                                    throw KNodeSystemException(
                                        code = "ERR_ZLIB_CORRUPT",
                                        errno = -5,
                                        syscall = "brotliDecompress",
                                        message = "Truncated Brotli stream"
                                    )
                                }
                                if (!finish) {
                                    break
                                }
                            }
                        }
                    }
                }
            }

            if (chunk.isEmpty()) {
                driveProcess(null)
            } else {
                chunk.usePinned { inPinned ->
                    driveProcess(inPinned.addressOf(0).reinterpret())
                }
            }

            if (totalBytes == 0) return ByteArray(0)
            if (result.size == 1) return result[0]
            val merged = ByteArray(totalBytes)
            var off = 0
            for (part in result) {
                part.copyInto(merged, off)
                off += part.size
            }
            return merged
        }

        override fun close() {
            if (!closed) {
                closed = true
                val toFree = streamPtr
                streamPtr = null
                if (toFree != null) {
                    knode_apple_compression_stream_destroy(toFree)
                }
            }
        }
    }
}
