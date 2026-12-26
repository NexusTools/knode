@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * JS-exported PKZIP entry metadata and uncompressed payload.
 */
@JsExport
@JsName("OpcZipEntry")
class JsOpcZipEntry(
    val path: String,
    val data: Uint8Array,
    val compressionMethod: Int = JsOpcCompressionAlgorithm.ZSTD.zipMethod,
    val crc32: Double = 0.0,
    val compressedSize: Double = data.byteLength.toDouble(),
    val uncompressedSize: Double = data.byteLength.toDouble(),
    val dosTime: Int = 0,
    val dosDate: Int = 0x5421
)
