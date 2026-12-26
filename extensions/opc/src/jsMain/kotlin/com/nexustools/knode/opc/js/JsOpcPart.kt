@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import com.nexustools.knode.opc.OpcPart
import com.nexustools.knode.opc.OpcPartUri
import com.nexustools.knode.opc.js.internal.toByteArray
import com.nexustools.knode.opc.js.internal.toJs
import com.nexustools.knode.opc.js.internal.withJsOpcErrorMapping
import org.khronos.webgl.Uint8Array
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

/**
 * JS-exported ECMA-376 OPC package part.
 */
@JsExport
@JsName("OpcPart")
class JsOpcPart(
    val uri: String,
    val contentType: String,
    val bytes: Uint8Array
) {
    private val delegate: OpcPart = withJsOpcErrorMapping {
        OpcPart(OpcPartUri.parse(uri), contentType, bytes.toByteArray())
    }

    val size: Int
        get() = delegate.size

    fun asText(): String = delegate.asText()

    fun asXml(): JsOpcXmlElement = withJsOpcErrorMapping {
        delegate.asXml().root.toJs()
    }

    fun asBinaryValue(): Any? =
        JsBinaryValueCodec.fromBinaryValue(delegate.asBinaryValue())

    internal fun unwrap(): OpcPart = delegate
}
