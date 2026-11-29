@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.model.KNodeQuerystringOptions

/**
 * 1:1 lazy wrapper over Node.js `node:querystring`.
 */
class NodeJsQueryStringModule : KNodeQuerystringModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:querystring")
    }

    override fun parse(
        str: String,
        sep: String,
        eq: String,
        options: KNodeQuerystringOptions
    ): Map<String, List<String>> {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "maxKeys", NodeJsModuleBridge.fromInt(options.maxKeys))
        options.decodeURIComponent?.let { customDecode ->
            NodeJsModuleBridge.setProp(
                opts,
                "decodeURIComponent",
                NodeJsModuleBridge.fn1Ret { raw ->
                    NodeJsModuleBridge.fromString(customDecode(NodeJsModuleBridge.asString(raw) ?: ""))
                }
            )
        }
        val res = NodeJsModuleBridge.call4(
            rawModule,
            "parse",
            NodeJsModuleBridge.fromString(str),
            NodeJsModuleBridge.fromString(sep),
            NodeJsModuleBridge.fromString(eq),
            opts
        ) ?: return emptyMap()
        val out = linkedMapOf<String, List<String>>()
        for (key in NodeJsModuleBridge.objectKeys(res)) {
            val v = NodeJsModuleBridge.getProp(res, key) ?: continue
            out[key] = if (NodeJsModuleBridge.isArray(v)) {
                NodeJsHelpers.toKotlinStringList(v)
            } else {
                listOf(NodeJsModuleBridge.asString(v) ?: "")
            }
        }
        return out
    }

    override fun stringify(obj: Map<String, List<String>>, sep: String, eq: String): String {
        val jsObj = NodeJsModuleBridge.newObject()
        for ((k, values) in obj) {
            if (values.size == 1) {
                NodeJsModuleBridge.setProp(jsObj, k, NodeJsModuleBridge.fromString(values[0]))
            } else {
                NodeJsModuleBridge.setProp(jsObj, k, NodeJsHelpers.toJsStringArray(values))
            }
        }
        return NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call3(
                rawModule,
                "stringify",
                jsObj,
                NodeJsModuleBridge.fromString(sep),
                NodeJsModuleBridge.fromString(eq)
            )
        ) ?: ""
    }

    override fun escape(str: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "escape", NodeJsModuleBridge.fromString(str))
        ) ?: ""

    override fun unescape(str: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "unescape", NodeJsModuleBridge.fromString(str))
        ) ?: ""
}
