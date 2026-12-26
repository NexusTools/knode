@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.opc.OpcCompressionAlgorithm
import com.nexustools.knode.opc.js.internal.dynamicToAlgorithmMap
import com.nexustools.knode.opc.js.internal.toCommon
import com.nexustools.knode.opc.js.internal.toJs
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * Compression options for JavaScript/TypeScript callers of [JsOpcPackage] and [JsOpcZipCodec].
 */
@JsExport
@JsName("OpcCompressionOptions")
class JsOpcCompressionOptions(
    val algorithm: JsOpcCompressionAlgorithm = JsOpcCompressionAlgorithm.ZSTD,
    val level: Int? = null,
    val dictionary: Uint8Array? = null,
    val storeExtensions: Array<String> = emptyArray(),
    perPartAlgorithm: Any? = null
) {
    private val perPartMap: LinkedHashMap<String, OpcCompressionAlgorithm> =
        dynamicToAlgorithmMap(perPartAlgorithm.asDynamic())

    fun setPartAlgorithm(partUri: String, algorithm: JsOpcCompressionAlgorithm): JsOpcCompressionOptions {
        perPartMap[partUri] = algorithm.toCommon()
        return this
    }

    fun resolveAlgorithmForPart(partUri: String): JsOpcCompressionAlgorithm =
        this.toCommon().resolveAlgorithmForPart(partUri).toJs()

    internal fun perPartAlgorithmMapSnapshot(): Map<String, OpcCompressionAlgorithm> =
        LinkedHashMap(perPartMap)
}
