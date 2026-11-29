@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.zlib

import com.nexustools.knode.desktop.windows.Win32DynamicLibraryLoader
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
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
    private val encLib by lazy { Win32DynamicLibraryLoader.openLibraryOrNull("brotlienc") }
    private val decLib by lazy { Win32DynamicLibraryLoader.openLibraryOrNull("brotlidec") }

    private val fnCompress: CPointer<
        CFunction<(Int, Int, Int, ULong, COpaquePointer?, CPointer<ULongVar>, COpaquePointer) -> Int>
    >? by lazy {
        encLib?.let { Win32DynamicLibraryLoader.getProcAddress(it, "BrotliEncoderCompress")?.reinterpret() }
    }

    private val fnDecompress: CPointer<
        CFunction<(ULong, COpaquePointer?, CPointer<ULongVar>, COpaquePointer) -> Int>
    >? by lazy {
        decLib?.let { Win32DynamicLibraryLoader.getProcAddress(it, "BrotliDecoderDecompress")?.reinterpret() }
    }

    actual fun compress(input: ByteArray): ByteArray? {
        val fn = fnCompress ?: return null
        val maxSize = maxOf(64, input.size + (input.size ushr 2) + 128)
        val out = ByteArray(maxSize)
        return memScoped {
            val outSizeVar = alloc<ULongVar>()
            outSizeVar.value = maxSize.toULong()
            val rc = input.usePinned { inPinned ->
                out.usePinned { outPinned ->
                    fn(
                        5, // quality
                        22, // lgwin
                        0, // BROTLI_MODE_GENERIC
                        input.size.toULong(),
                        if (input.isEmpty()) null else inPinned.addressOf(0),
                        outSizeVar.ptr,
                        outPinned.addressOf(0)
                    )
                }
            }
            if (rc == 1) out.copyOf(outSizeVar.value.toInt()) else null
        }
    }

    actual fun decompress(input: ByteArray): ByteArray? {
        val fn = fnDecompress ?: return null
        var capacity = maxOf(64, input.size * 4)
        for (attempt in 0 until 4) {
            val out = ByteArray(capacity)
            val decoded = memScoped {
                val outSizeVar = alloc<ULongVar>()
                outSizeVar.value = capacity.toULong()
                val rc = input.usePinned { inPinned ->
                    out.usePinned { outPinned ->
                        fn(
                            input.size.toULong(),
                            if (input.isEmpty()) null else inPinned.addressOf(0),
                            outSizeVar.ptr,
                            outPinned.addressOf(0)
                        )
                    }
                }
                if (rc == 1) out.copyOf(outSizeVar.value.toInt()) else null
            }
            if (decoded != null) return decoded
            capacity *= 4
        }
        return null
    }
}
