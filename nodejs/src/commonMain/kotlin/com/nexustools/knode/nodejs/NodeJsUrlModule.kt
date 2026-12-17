@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:url`.
 */
class NodeJsUrlModule : KNodeUrlModule {
    private var cached: NodeUrlExternal? = null

    private inline fun raw(): NodeUrlExternal =
        cached ?: loadNodeBuiltin<NodeUrlExternal>("node:url").also { cached = it }

    override fun parseUrl(input: String, base: String?): KNodeUrlObject {
        val obj = mapNodeError {
            val ctor = raw().URL
            if (base != null) {
                jsConstruct2(ctor, jsFromString(input), jsFromString(base))
            } else {
                jsConstruct1(ctor, jsFromString(input))
            }
        }
        return NativeUrlObject(castJsAny(obj))
    }

    override fun createSearchParams(init: String): KNodeUrlSearchParams {
        val rawParams = jsConstruct1(raw().URLSearchParams, jsFromString(init))
        return NativeSearchParams(castJsAny(rawParams))
    }

    override fun format(url: KNodeUrlObject): String =
        if (url is NativeUrlObject) {
            raw().format(url.raw)
        } else {
            url.href
        }

    override fun fileURLToPath(url: String): String =
        mapNodeError { raw().fileURLToPath(url) }

    override fun pathToFileURL(path: String): KNodeUrlObject =
        NativeUrlObject(mapNodeError { raw().pathToFileURL(path) })

    override fun domainToASCII(domain: String): String =
        raw().domainToASCII(domain)

    override fun domainToUnicode(domain: String): String =
        raw().domainToUnicode(domain)

    private class NativeUrlObject(val raw: NodeUrlObjectExternal) : KNodeUrlObject {
        private var cachedSearchParams: KNodeUrlSearchParams? = null

        override var href: String
            get() = raw.href
            set(value) { mapNodeError { raw.href = value } }

        override val origin: String
            get() = raw.origin

        override var protocol: String
            get() = raw.protocol
            set(value) { raw.protocol = value }

        override var username: String
            get() = raw.username
            set(value) { raw.username = value }

        override var password: String
            get() = raw.password
            set(value) { raw.password = value }

        override var host: String
            get() = raw.host
            set(value) { raw.host = value }

        override var hostname: String
            get() = raw.hostname
            set(value) { raw.hostname = value }

        override var port: String
            get() = raw.port
            set(value) { raw.port = value }

        override var pathname: String
            get() = raw.pathname
            set(value) { raw.pathname = value }

        override var search: String
            get() = raw.search
            set(value) { raw.search = value }

        override val searchParams: KNodeUrlSearchParams
            get() = cachedSearchParams ?: NativeSearchParams(raw.searchParams).also { cachedSearchParams = it }

        override var hash: String
            get() = raw.hash
            set(value) { raw.hash = value }

        override fun toString(): String = href
    }

    private class NativeSearchParams(private val raw: NodeUrlSearchParamsExternal) : KNodeUrlSearchParams {
        override val size: Int
            get() = jsAsInt(raw.size) ?: entries().size

        override fun append(name: String, value: String) {
            raw.append(name, value)
        }

        override fun delete(name: String, value: String?) {
            if (value != null) raw.delete(name, value) else raw.delete(name)
        }

        override fun get(name: String): String? = raw.get(name)

        override fun getAll(name: String): List<String> =
            NodeJsHelpers.toKotlinStringList(raw.getAll(name))

        override fun has(name: String, value: String?): Boolean =
            if (value != null) raw.has(name, value) else raw.has(name)

        override fun set(name: String, value: String) {
            raw.set(name, value)
        }

        override fun sort() {
            raw.sort()
        }

        override fun entries(): List<Pair<String, String>> {
            val pairs = jsArrayFromIterable(raw.entries()) ?: return emptyList()
            val len = jsArrayLength(pairs)
            return List(len) { i ->
                val pair = jsArrayGet(pairs, i)!!
                val k = jsAsString(jsArrayGet(pair, 0)) ?: ""
                val v = jsAsString(jsArrayGet(pair, 1)) ?: ""
                k to v
            }
        }

        override fun keys(): List<String> =
            NodeJsHelpers.toKotlinStringList(jsArrayFromIterable(raw.keys()))

        override fun values(): List<String> =
            NodeJsHelpers.toKotlinStringList(jsArrayFromIterable(raw.values()))

        override fun toString(): String = raw.serialize()
    }
}
