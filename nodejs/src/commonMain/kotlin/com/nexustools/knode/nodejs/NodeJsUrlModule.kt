@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams

/**
 * 1:1 lazy wrapper over Node.js `node:url`.
 */
class NodeJsUrlModule : KNodeUrlModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:url")
    }

    override fun parseUrl(input: String, base: String?): KNodeUrlObject {
        val raw = if (base != null) {
            NodeJsModuleBridge.construct2(
                rawModule,
                "URL",
                NodeJsModuleBridge.fromString(input),
                NodeJsModuleBridge.fromString(base)
            )
        } else {
            NodeJsModuleBridge.construct1(rawModule, "URL", NodeJsModuleBridge.fromString(input))
        }
        return NativeUrlObject(raw)
    }

    override fun createSearchParams(init: String): KNodeUrlSearchParams {
        val raw = NodeJsModuleBridge.construct1(
            rawModule,
            "URLSearchParams",
            NodeJsModuleBridge.fromString(init)
        )
        return NativeSearchParams(raw)
    }

    override fun format(url: KNodeUrlObject): String =
        if (url is NativeUrlObject) {
            NodeJsModuleBridge.asString(NodeJsModuleBridge.call1(rawModule, "format", url.raw)) ?: url.href
        } else {
            url.href
        }

    override fun fileURLToPath(url: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "fileURLToPath", NodeJsModuleBridge.fromString(url))
        ) ?: ""

    override fun pathToFileURL(path: String): KNodeUrlObject {
        val raw = NodeJsModuleBridge.call1(rawModule, "pathToFileURL", NodeJsModuleBridge.fromString(path))!!
        return NativeUrlObject(raw)
    }

    override fun domainToASCII(domain: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "domainToASCII", NodeJsModuleBridge.fromString(domain))
        ) ?: ""

    override fun domainToUnicode(domain: String): String =
        NodeJsModuleBridge.asString(
            NodeJsModuleBridge.call1(rawModule, "domainToUnicode", NodeJsModuleBridge.fromString(domain))
        ) ?: ""

    private class NativeUrlObject(val raw: JsAny) : KNodeUrlObject {
        override var href: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "href")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "href", NodeJsModuleBridge.fromString(value)) }

        override val origin: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "origin")) ?: ""

        override var protocol: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "protocol")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "protocol", NodeJsModuleBridge.fromString(value)) }

        override var username: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "username")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "username", NodeJsModuleBridge.fromString(value)) }

        override var password: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "password")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "password", NodeJsModuleBridge.fromString(value)) }

        override var host: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "host")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "host", NodeJsModuleBridge.fromString(value)) }

        override var hostname: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "hostname")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "hostname", NodeJsModuleBridge.fromString(value)) }

        override var port: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "port")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "port", NodeJsModuleBridge.fromString(value)) }

        override var pathname: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "pathname")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "pathname", NodeJsModuleBridge.fromString(value)) }

        override var search: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "search")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "search", NodeJsModuleBridge.fromString(value)) }

        override val searchParams: KNodeUrlSearchParams by lazy {
            NativeSearchParams(NodeJsModuleBridge.getProp(raw, "searchParams")!!)
        }

        override var hash: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "hash")) ?: ""
            set(value) { NodeJsModuleBridge.setProp(raw, "hash", NodeJsModuleBridge.fromString(value)) }

        override fun toString(): String = href
    }

    private class NativeSearchParams(private val raw: JsAny) : KNodeUrlSearchParams {
        override val size: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "size")) ?: entries().size

        override fun append(name: String, value: String) {
            NodeJsModuleBridge.call2(
                raw,
                "append",
                NodeJsModuleBridge.fromString(name),
                NodeJsModuleBridge.fromString(value)
            )
        }

        override fun delete(name: String, value: String?) {
            if (value != null) {
                NodeJsModuleBridge.call2(
                    raw,
                    "delete",
                    NodeJsModuleBridge.fromString(name),
                    NodeJsModuleBridge.fromString(value)
                )
            } else {
                NodeJsModuleBridge.call1(raw, "delete", NodeJsModuleBridge.fromString(name))
            }
        }

        override fun get(name: String): String? =
            NodeJsModuleBridge.asString(
                NodeJsModuleBridge.call1(raw, "get", NodeJsModuleBridge.fromString(name))
            )

        override fun getAll(name: String): List<String> =
            NodeJsHelpers.toKotlinStringList(
                NodeJsModuleBridge.call1(raw, "getAll", NodeJsModuleBridge.fromString(name))
            )

        override fun has(name: String, value: String?): Boolean {
            val res = if (value != null) {
                NodeJsModuleBridge.call2(
                    raw,
                    "has",
                    NodeJsModuleBridge.fromString(name),
                    NodeJsModuleBridge.fromString(value)
                )
            } else {
                NodeJsModuleBridge.call1(raw, "has", NodeJsModuleBridge.fromString(name))
            }
            return NodeJsModuleBridge.asBoolean(res) ?: false
        }

        override fun set(name: String, value: String) {
            NodeJsModuleBridge.call2(
                raw,
                "set",
                NodeJsModuleBridge.fromString(name),
                NodeJsModuleBridge.fromString(value)
            )
        }

        override fun sort() {
            NodeJsModuleBridge.call0(raw, "sort")
        }

        override fun entries(): List<Pair<String, String>> {
            val g = NodeJsModuleBridge.globalThisObject()
            val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
            val pairs = NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(raw, "entries"))
                ?: return emptyList()
            val len = NodeJsModuleBridge.arrayLength(pairs)
            return List(len) { i ->
                val pair = NodeJsModuleBridge.arrayGet(pairs, i)!!
                val k = NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(pair, 0)) ?: ""
                val v = NodeJsModuleBridge.asString(NodeJsModuleBridge.arrayGet(pair, 1)) ?: ""
                k to v
            }
        }

        override fun keys(): List<String> {
            val g = NodeJsModuleBridge.globalThisObject()
            val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
            val items = NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(raw, "keys"))
            return NodeJsHelpers.toKotlinStringList(items)
        }

        override fun values(): List<String> {
            val g = NodeJsModuleBridge.globalThisObject()
            val arrayCtor = NodeJsModuleBridge.getProp(g, "Array")!!
            val items = NodeJsModuleBridge.call1(arrayCtor, "from", NodeJsModuleBridge.call0(raw, "values"))
            return NodeJsHelpers.toKotlinStringList(items)
        }

        override fun toString(): String =
            NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(raw, "toString")) ?: ""
    }
}
