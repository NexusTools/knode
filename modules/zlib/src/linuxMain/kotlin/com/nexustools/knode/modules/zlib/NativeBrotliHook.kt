@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    KNodeInternalNativeSpi::class
)

package com.nexustools.knode.modules.zlib

import com.nexustools.knode.desktop.linux.PosixDynamicLibraryLoader
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeZlibConstants
import com.nexustools.knode.model.KNodeZlibOptions
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.Pinned
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value

internal actual object NativeBrotliHook {
    private const val BROTLI_PARAM_QUALITY = 1
    private const val BROTLI_PARAM_LGWIN = 2

    private const val BROTLI_OPERATION_FLUSH = 1
    private const val BROTLI_OPERATION_FINISH = 2

    private const val BROTLI_DECODER_RESULT_ERROR = 0
    private const val BROTLI_DECODER_RESULT_SUCCESS = 1
    private const val BROTLI_DECODER_RESULT_NEEDS_MORE_INPUT = 2
    private const val BROTLI_DECODER_RESULT_NEEDS_MORE_OUTPUT = 3

    private val encLib by lazy {
        PosixDynamicLibraryLoader.openLibraryOrNull("libbrotlienc.so.1")
            ?: PosixDynamicLibraryLoader.openLibraryOrNull("libbrotlienc.so")
            ?: PosixDynamicLibraryLoader.openLibraryOrNull("brotlienc")
    }
    private val decLib by lazy {
        PosixDynamicLibraryLoader.openLibraryOrNull("libbrotlidec.so.1")
            ?: PosixDynamicLibraryLoader.openLibraryOrNull("libbrotlidec.so")
            ?: PosixDynamicLibraryLoader.openLibraryOrNull("brotlidec")
    }

    private val fnEncCreate: CPointer<
        CFunction<(COpaquePointer?, COpaquePointer?, COpaquePointer?) -> COpaquePointer?>
    >? by lazy {
        encLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliEncoderCreateInstance")?.reinterpret() }
    }
    private val fnEncSetParam: CPointer<
        CFunction<(COpaquePointer, Int, UInt) -> Int>
    >? by lazy {
        encLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliEncoderSetParameter")?.reinterpret() }
    }
    private val fnEncCompressStream: CPointer<
        CFunction<(COpaquePointer, Int, CPointer<ULongVar>, CPointer<COpaquePointerVar>, CPointer<ULongVar>, CPointer<COpaquePointerVar>, CPointer<ULongVar>?) -> Int>
    >? by lazy {
        encLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliEncoderCompressStream")?.reinterpret() }
    }
    private val fnEncHasMoreOutput: CPointer<
        CFunction<(COpaquePointer) -> Int>
    >? by lazy {
        encLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliEncoderHasMoreOutput")?.reinterpret() }
    }
    private val fnEncIsFinished: CPointer<
        CFunction<(COpaquePointer) -> Int>
    >? by lazy {
        encLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliEncoderIsFinished")?.reinterpret() }
    }
    private val fnEncDestroy: CPointer<
        CFunction<(COpaquePointer) -> Unit>
    >? by lazy {
        encLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliEncoderDestroyInstance")?.reinterpret() }
    }

    private val fnDecCreate: CPointer<
        CFunction<(COpaquePointer?, COpaquePointer?, COpaquePointer?) -> COpaquePointer?>
    >? by lazy {
        decLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliDecoderCreateInstance")?.reinterpret() }
    }
    private val fnDecDecompressStream: CPointer<
        CFunction<(COpaquePointer, CPointer<ULongVar>, CPointer<COpaquePointerVar>, CPointer<ULongVar>, CPointer<COpaquePointerVar>, CPointer<ULongVar>?) -> Int>
    >? by lazy {
        decLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliDecoderDecompressStream")?.reinterpret() }
    }
    private val fnDecDestroy: CPointer<
        CFunction<(COpaquePointer) -> Unit>
    >? by lazy {
        decLib?.let { PosixDynamicLibraryLoader.findSymbol(it, "BrotliDecoderDestroyInstance")?.reinterpret() }
    }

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
        LinuxBrotliEncoderSession(options)

    actual fun createDecompressSession(options: KNodeZlibOptions): ZlibStreamSession =
        LinuxBrotliDecoderSession(options)

    private class LinuxBrotliEncoderSession(options: KNodeZlibOptions) : ZlibStreamSession {
        private val createFn = fnEncCreate ?: unsupportedBrotli()
        private val setParamFn = fnEncSetParam ?: unsupportedBrotli()
        private val compressFn = fnEncCompressStream ?: unsupportedBrotli()
        private val hasMoreFn = fnEncHasMoreOutput ?: unsupportedBrotli()
        private val isFinishedFn = fnEncIsFinished ?: unsupportedBrotli()
        private val destroyFn = fnEncDestroy ?: unsupportedBrotli()

        private val state: COpaquePointer = createFn(null, null, null)
            ?: throw KNodeSystemException("ERR_ZLIB_MEM", -12, "brotliCompress", "Failed to create Brotli encoder")
        private val outChunk = ByteArray(maxOf(4096, options.chunkSize))
        private var closed = false

        init {
            val quality = if (options.level == KNodeZlibConstants.Z_DEFAULT_COMPRESSION) 5 else options.level.coerceIn(0, 11)
            val lgwin = options.windowBits.coerceIn(10, 24)
            setParamFn(state, BROTLI_PARAM_QUALITY, quality.toUInt())
            setParamFn(state, BROTLI_PARAM_LGWIN, lgwin.toUInt())
        }

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed) return ByteArray(0)
            val op = if (finish) BROTLI_OPERATION_FINISH else BROTLI_OPERATION_FLUSH
            val parts = ArrayList<ByteArray>()
            var total = 0

            fun runWithPinnedInput(inPinned: Pinned<ByteArray>?) = memScoped {
                val availIn = alloc<ULongVar>()
                val nextIn = alloc<COpaquePointerVar>()
                val availOut = alloc<ULongVar>()
                val nextOut = alloc<COpaquePointerVar>()

                availIn.value = chunk.size.toULong()
                nextIn.value = inPinned?.addressOf(0)

                outChunk.usePinned { outPinned ->
                    while (true) {
                        availOut.value = outChunk.size.toULong()
                        nextOut.value = outPinned.addressOf(0)
                        val ok = compressFn(state, op, availIn.ptr, nextIn.ptr, availOut.ptr, nextOut.ptr, null)
                        if (ok == 0) {
                            throw KNodeSystemException("ERR_ZLIB_CORRUPT", -5, "brotliCompress", "BrotliEncoderCompressStream failed")
                        }
                        val produced = outChunk.size - availOut.value.toInt()
                        if (produced > 0) {
                            parts.add(outChunk.copyOf(produced))
                            total += produced
                        }
                        val done = availIn.value == 0uL &&
                            hasMoreFn(state) == 0 &&
                            (!finish || isFinishedFn(state) != 0) &&
                            availOut.value > 0uL
                        if (done) break
                    }
                }
            }

            if (chunk.isEmpty()) {
                runWithPinnedInput(null)
            } else {
                chunk.usePinned { inPinned ->
                    runWithPinnedInput(inPinned)
                }
            }

            return mergeParts(parts, total)
        }

        override fun close() {
            if (!closed) {
                closed = true
                destroyFn(state)
            }
        }
    }

    private class LinuxBrotliDecoderSession(options: KNodeZlibOptions) : ZlibStreamSession {
        private val createFn = fnDecCreate ?: unsupportedBrotli()
        private val decompressFn = fnDecDecompressStream ?: unsupportedBrotli()
        private val destroyFn = fnDecDestroy ?: unsupportedBrotli()

        private val state: COpaquePointer = createFn(null, null, null)
            ?: throw KNodeSystemException("ERR_ZLIB_MEM", -12, "brotliDecompress", "Failed to create Brotli decoder")
        private val outChunk = ByteArray(maxOf(4096, options.chunkSize))
        private var finished = false
        private var closed = false

        override fun processChunk(chunk: ByteArray, finish: Boolean): ByteArray {
            if (closed || finished) return ByteArray(0)
            val parts = ArrayList<ByteArray>()
            var total = 0

            fun runWithPinnedInput(inPinned: Pinned<ByteArray>?) = memScoped {
                val availIn = alloc<ULongVar>()
                val nextIn = alloc<COpaquePointerVar>()
                val availOut = alloc<ULongVar>()
                val nextOut = alloc<COpaquePointerVar>()

                availIn.value = chunk.size.toULong()
                nextIn.value = inPinned?.addressOf(0)

                outChunk.usePinned { outPinned ->
                    while (true) {
                        availOut.value = outChunk.size.toULong()
                        nextOut.value = outPinned.addressOf(0)
                        val res = decompressFn(state, availIn.ptr, nextIn.ptr, availOut.ptr, nextOut.ptr, null)
                        val produced = outChunk.size - availOut.value.toInt()
                        if (produced > 0) {
                            parts.add(outChunk.copyOf(produced))
                            total += produced
                        }
                        when (res) {
                            BROTLI_DECODER_RESULT_ERROR -> throw KNodeSystemException(
                                code = "ERR_ZLIB_CORRUPT",
                                errno = -5,
                                syscall = "brotliDecompress",
                                message = "Corrupt Brotli stream"
                            )
                            BROTLI_DECODER_RESULT_SUCCESS -> {
                                finished = true
                                break
                            }
                            BROTLI_DECODER_RESULT_NEEDS_MORE_OUTPUT -> continue
                            BROTLI_DECODER_RESULT_NEEDS_MORE_INPUT -> {
                                if (finish) {
                                    throw KNodeSystemException(
                                        code = "ERR_ZLIB_CORRUPT",
                                        errno = -5,
                                        syscall = "brotliDecompress",
                                        message = "Truncated Brotli stream"
                                    )
                                }
                                break
                            }
                            else -> throw KNodeSystemException(
                                code = "ERR_ZLIB_CORRUPT",
                                errno = -5,
                                syscall = "brotliDecompress",
                                message = "Unexpected Brotli decoder status=$res"
                            )
                        }
                    }
                }
            }

            if (chunk.isEmpty()) {
                runWithPinnedInput(null)
            } else {
                chunk.usePinned { inPinned ->
                    runWithPinnedInput(inPinned)
                }
            }

            return mergeParts(parts, total)
        }

        override fun close() {
            if (!closed) {
                closed = true
                destroyFn(state)
            }
        }
    }

    private fun unsupportedBrotli(): Nothing = throw KNodeUnsupportedCapabilityException(
        capability = "brotli",
        message = "Brotli requires native libbrotlienc/libbrotlidec shared libraries"
    )

    private fun mergeParts(parts: List<ByteArray>, total: Int): ByteArray {
        if (total == 0) return ByteArray(0)
        if (parts.size == 1) return parts[0]
        val out = ByteArray(total)
        var off = 0
        for (p in parts) {
            p.copyInto(out, off)
            off += p.size
        }
        return out
    }
}
