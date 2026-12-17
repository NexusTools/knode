@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.model.KNodeQuerystringOptions
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:querystring`.
 */
class NodeJsQueryStringModule : KNodeQuerystringModule {
    private var cached: NodeQuerystringExternal? = null

    private inline fun raw(): NodeQuerystringExternal =
        cached ?: loadNodeBuiltin<NodeQuerystringExternal>("node:querystring").also { cached = it }

    override fun parse(
        str: String,
        sep: String,
        eq: String,
        options: KNodeQuerystringOptions
    ): Map<String, List<String>> {
        val opts = newJsObjectAs<NodeQuerystringOptionsExternal>().apply {
            maxKeys = options.maxKeys
            options.decodeURIComponent?.let { customDecode ->
                decodeURIComponent = jsFn1Ret { rawVal -> jsFromString(customDecode(jsAsString(rawVal) ?: "")) }
            }
        }
        val res = raw().parse(str, sep, eq, opts) ?: return emptyMap()
        val out = linkedMapOf<String, List<String>>()
        for (key in jsObjectKeys(res)) {
            val v = jsGetProp(res, key) ?: continue
            out[key] = if (jsIsArray(v)) {
                NodeJsHelpers.toKotlinStringList(v)
            } else {
                listOf(jsAsString(v) ?: "")
            }
        }
        return out
    }

    override fun stringify(obj: Map<String, List<String>>, sep: String, eq: String): String {
        val jsObj = newJsObject()
        for ((k, values) in obj) {
            if (values.size == 1) {
                jsSetProp(jsObj, k, jsFromString(values[0]))
            } else {
                jsSetProp(jsObj, k, NodeJsHelpers.toJsStringArray(values))
            }
        }
        return raw().stringify(jsObj, sep, eq)
    }

    override fun escape(str: String): String = raw().escape(str)

    override fun unescape(str: String): String = raw().unescape(str)
}
