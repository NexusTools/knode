@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.opc.js

import com.nexustools.knode.opc.OpcXmlCodec
import com.nexustools.knode.opc.OpcXmlDocument
import com.nexustools.knode.opc.js.internal.toCommon
import com.nexustools.knode.opc.js.internal.toJs
import com.nexustools.knode.opc.js.internal.withJsOpcErrorMapping
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

/**
 * JS-exported XML parser and deterministic writer backed by `knode:extensions:htmlparser`.
 */
@JsExport
@JsName("OpcXmlCodec")
class JsOpcXmlCodec private constructor() {
    companion object {
        @JsStatic
        fun parse(xml: String): JsOpcXmlElement = withJsOpcErrorMapping {
            OpcXmlCodec.parse(xml).root.toJs()
        }

        @JsStatic
        fun stringify(
            root: JsOpcXmlElement,
            indent: Int = 2,
            includeDeclaration: Boolean = true
        ): String = withJsOpcErrorMapping {
            OpcXmlCodec.stringify(
                document = OpcXmlDocument(root = root.toCommon()),
                indent = indent,
                includeDeclaration = includeDeclaration
            )
        }
    }
}
