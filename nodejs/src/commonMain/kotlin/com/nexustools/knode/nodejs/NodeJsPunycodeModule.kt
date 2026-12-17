@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodePunycodeModule
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:punycode`.
 */
class NodeJsPunycodeModule : KNodePunycodeModule {
    private var cached: NodePunycodeExternal? = null

    private inline fun raw(): NodePunycodeExternal =
        cached ?: loadNodeBuiltin<NodePunycodeExternal>("node:punycode").also { cached = it }

    override val version: String
        get() = raw().version ?: ""

    override fun decode(input: String): String = mapNodeError { raw().decode(input) }

    override fun encode(input: String): String = mapNodeError { raw().encode(input) }

    override fun toASCII(domain: String): String = mapNodeError { raw().toASCII(domain) }

    override fun toUnicode(domain: String): String {
        val at = domain.lastIndexOf('@')
        val normalized = if (at >= 0) {
            domain.substring(0, at + 1) + normalizeDomainPart(domain.substring(at + 1))
        } else {
            normalizeDomainPart(domain)
        }
        return mapNodeError { raw().toUnicode(normalized) }
    }

    private fun normalizeDomainPart(part: String): String {
        if (!part.contains("xn--", ignoreCase = true)) return part
        return part.split('.').joinToString(".") { label ->
            val lower = label.lowercase()
            if (lower.startsWith("xn--")) lower else label
        }
    }
}
