@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.opc.OpcCrc32
import com.nexustools.knode.opc.OpcZipArchive
import com.nexustools.knode.opc.OpcZipCodec
import com.nexustools.knode.opc.js.internal.jsOpcPromise
import com.nexustools.knode.opc.js.internal.toByteArray
import com.nexustools.knode.opc.js.internal.toCommon
import com.nexustools.knode.opc.js.internal.toJs
import com.nexustools.knode.opc.js.internal.toUint8Array
import com.nexustools.knode.opc.js.internal.withJsOpcErrorMapping
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

/**
 * JS-exported PKZIP codec supporting Zstd (method `93`), DEFLATE (method `8`), STORE (method `0`),
 * ZIP64 extra fields, UTF-8 filenames, and strict CRC-32 checks.
 */
@JsExport
@JsName("OpcZipCodec")
class JsOpcZipCodec private constructor() {
    companion object {
        @JsStatic
        fun encode(
            entries: Array<JsOpcZipEntry>,
            options: JsOpcCompressionOptions = JsOpcCompressionOptions(),
            forceZip64: Boolean = false
        ): Uint8Array = withJsOpcErrorMapping {
            val archive = OpcZipArchive(entries.map { it.toCommon() })
            OpcZipCodec.encode(archive, options.toCommon(), forceZip64 = forceZip64).toUint8Array()
        }

        @JsStatic
        fun encodeAsync(
            entries: Array<JsOpcZipEntry>,
            options: JsOpcCompressionOptions = JsOpcCompressionOptions(),
            forceZip64: Boolean = false
        ): Promise<Uint8Array> = jsOpcPromise {
            val archive = OpcZipArchive(entries.map { it.toCommon() })
            OpcZipCodec.encodeAsync(archive, options.toCommon(), forceZip64 = forceZip64).toUint8Array()
        }

        @JsStatic
        fun decode(bytes: Uint8Array, dictionary: Uint8Array? = null): Array<JsOpcZipEntry> =
            withJsOpcErrorMapping {
                val archive = OpcZipCodec.decode(bytes.toByteArray(), dictionary?.toByteArray())
                val list = archive.entries
                Array(list.size) { idx -> list[idx].toJs() }
            }

        @JsStatic
        fun decodeAsync(bytes: Uint8Array, dictionary: Uint8Array? = null): Promise<Array<JsOpcZipEntry>> =
            jsOpcPromise {
                val archive = OpcZipCodec.decodeAsync(bytes.toByteArray(), dictionary?.toByteArray())
                val list = archive.entries
                Array(list.size) { idx -> list[idx].toJs() }
            }

        @JsStatic
        fun crc32(bytes: Uint8Array): Double =
            OpcCrc32.compute(bytes.toByteArray()).toDouble()
    }
}
