package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.model.KNodeQuerystringOptions

/**
 * Pure browser implementation of `node:querystring`.
 */
class WebQueryStringModule : KNodeQuerystringModule {
    override fun parse(
        str: String,
        sep: String,
        eq: String,
        options: KNodeQuerystringOptions
    ): Map<String, List<String>> {
        if (str.isEmpty()) return emptyMap()
        val out = linkedMapOf<String, MutableList<String>>()
        val decodeFn = options.decodeURIComponent ?: ::unescape
        val parts = if (sep.isEmpty()) listOf(str) else str.split(sep)
        var count = 0
        for (part in parts) {
            if (options.maxKeys > 0 && count >= options.maxKeys) break
            val eqIdx = if (eq.isEmpty()) -1 else part.indexOf(eq)
            val rawK = if (eqIdx >= 0) part.substring(0, eqIdx) else part
            val rawV = if (eqIdx >= 0) part.substring(eqIdx + eq.length) else ""
            val k = decodeFn(rawK.replace('+', ' '))
            val v = decodeFn(rawV.replace('+', ' '))
            out.getOrPut(k) { mutableListOf() }.add(v)
            count++
        }
        return out
    }

    override fun stringify(obj: Map<String, List<String>>, sep: String, eq: String): String {
        val parts = mutableListOf<String>()
        for ((k, values) in obj) {
            val encK = escape(k)
            for (v in values) {
                parts.add("$encK$eq${escape(v)}")
            }
        }
        return parts.joinToString(sep)
    }

    override fun escape(str: String): String {
        val g = WebPlatformBridge.globalThisObject()
        return WebPlatformBridge.asString(
            WebPlatformBridge.call1(g, "encodeURIComponent", WebPlatformBridge.fromString(str))
        ) ?: str
    }

    override fun unescape(str: String): String {
        val g = WebPlatformBridge.globalThisObject()
        return WebPlatformBridge.asString(
            WebPlatformBridge.call1(g, "decodeURIComponent", WebPlatformBridge.fromString(str))
        ) ?: str
    }
}
