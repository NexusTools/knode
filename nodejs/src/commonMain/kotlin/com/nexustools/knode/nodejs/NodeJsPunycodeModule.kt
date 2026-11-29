@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodePunycodeModule
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:punycode`.
 */
class NodeJsPunycodeModule : KNodePunycodeModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:punycode")
    }

    override val version: String
        get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(rawModule, "version")) ?: ""

    override fun decode(input: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "decode", NodeJsModuleBridge.fromString(input))
        ) ?: ""

    override fun encode(input: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "encode", NodeJsModuleBridge.fromString(input))
        ) ?: ""

    override fun toASCII(domain: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "toASCII", NodeJsModuleBridge.fromString(domain))
        ) ?: ""

    override fun toUnicode(domain: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "toUnicode", NodeJsModuleBridge.fromString(domain))
        ) ?: ""
}
