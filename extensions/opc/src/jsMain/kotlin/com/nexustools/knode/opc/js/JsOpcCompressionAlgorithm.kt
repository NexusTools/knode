@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Compression algorithm supported in PKZIP/OPC containers (`ZSTD` = 93 default, `DEFLATE` = 8, `STORE` = 0).
 */
@JsExport
@JsName("OpcCompressionAlgorithm")
enum class JsOpcCompressionAlgorithm(val zipMethod: Int) {
    ZSTD(93),
    DEFLATE(8),
    STORE(0)
}
