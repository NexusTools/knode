@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.zlib

import com.nexustools.knode.apple.AppleDynamicLibraryLoader
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned

internal actual object NativeBrotliHook {
    // Apple libcompression exposes COMPRESSION_BROTLI = 0xB02 (raw LZ/Brotli decoder)
    private const val COMPRESSION_BROTLI = 0xB02

    private val libCompression by lazy {
        AppleDynamicLibraryLoader.openLibraryOrNull("/usr/lib/libcompression.dylib")
    }

    private val fnEncodeBuffer: CPointer<
        CFunction<(COpaquePointer, ULong, COpaquePointer?, ULong, COpaquePointer?, Int) -> ULong>
    >? by lazy {
        libCompression?.let { AppleDynamicLibraryLoader.findSymbol(it, "compression_encode_buffer")?.reinterpret() }
    }

    private val fnDecodeBuffer: CPointer<
        CFunction<(COpaquePointer, ULong, COpaquePointer?, ULong, COpaquePointer?, Int) -> ULong>
    >? by lazy {
        libCompression?.let { AppleDynamicLibraryLoader.findSymbol(it, "compression_decode_buffer")?.reinterpret() }
    }

    actual fun compress(input: ByteArray): ByteArray? {
        if (input.isEmpty()) return null
        val fn = fnEncodeBuffer ?: return null
        val out = ByteArray(maxOf(64, input.size + (input.size ushr 2) + 128))
        val written = input.usePinned { inPinned ->
            out.usePinned { outPinned ->
                fn(
                    outPinned.addressOf(0),
                    out.size.toULong(),
                    inPinned.addressOf(0),
                    input.size.toULong(),
                    null,
                    COMPRESSION_BROTLI
                ).toInt()
            }
        }
        return if (written > 0) out.copyOf(written) else null
    }

    actual fun decompress(input: ByteArray): ByteArray? {
        if (input.isEmpty()) return null
        val fn = fnDecodeBuffer ?: return null
        var capacity = maxOf(64, input.size * 4)
        for (attempt in 0 until 4) {
            val out = ByteArray(capacity)
            val decoded = input.usePinned { inPinned ->
                out.usePinned { outPinned ->
                    fn(
                        outPinned.addressOf(0),
                        out.size.toULong(),
                        inPinned.addressOf(0),
                        input.size.toULong(),
                        null,
                        COMPRESSION_BROTLI
                    ).toInt()
                }
            }
            if (decoded in 1 until capacity) {
                return out.copyOf(decoded)
            }
            capacity *= 4
        }
        return null
    }
}
