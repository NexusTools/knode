@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams
import com.nexustools.knode.exception.KNodeException
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `URL` and `URLSearchParams` implementation for `node:url`.
 */
class WebUrlModule : KNodeUrlModule {
    override fun parseUrl(input: String, base: String?): KNodeUrlObject =
        BrowserUrlObject(WebPlatformBridge.createUrl(input, base))

    override fun createSearchParams(init: String): KNodeUrlSearchParams =
        BrowserSearchParams(WebPlatformBridge.createUrlSearchParams(init))

    override fun format(url: KNodeUrlObject): String = url.href

    override fun fileURLToPath(url: String): String {
        val parsed = parseUrl(url)
        if (parsed.protocol != "file:") {
            throw KNodeException("The URL must be of scheme file", code = "ERR_INVALID_URL_SCHEME")
        }
        return decodeUriPath(parsed.pathname)
    }

    override fun pathToFileURL(path: String): KNodeUrlObject {
        val norm = WebPathModule().posix.resolve(path)
        val encoded = norm.split('/').joinToString("/") { encodeUriSegment(it) }
        return parseUrl("file://$encoded")
    }

    override fun domainToASCII(domain: String): String {
        if (domain.isEmpty()) return ""
        return parseUrl("http://$domain").hostname
    }

    override fun domainToUnicode(domain: String): String {
        if (domain.isEmpty()) return ""
        return WebPunycodeModule().toUnicode(domainToASCII(domain))
    }

    private fun decodeUriPath(pathname: String): String {
        val g = WebPlatformBridge.globalThisObject()
        return WebPlatformBridge.asString(
            WebPlatformBridge.call1(g, "decodeURIComponent", WebPlatformBridge.fromString(pathname))
        ) ?: pathname
    }

    private fun encodeUriSegment(seg: String): String {
        val g = WebPlatformBridge.globalThisObject()
        return WebPlatformBridge.asString(
            WebPlatformBridge.call1(g, "encodeURIComponent", WebPlatformBridge.fromString(seg))
        ) ?: seg
    }

    private class BrowserUrlObject(private val raw: JsAny) : KNodeUrlObject {
        override var href: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "href")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "href", WebPlatformBridge.fromString(value)) }

        override val origin: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "origin")) ?: ""

        override var protocol: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "protocol")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "protocol", WebPlatformBridge.fromString(value)) }

        override var username: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "username")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "username", WebPlatformBridge.fromString(value)) }

        override var password: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "password")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "password", WebPlatformBridge.fromString(value)) }

        override var host: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "host")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "host", WebPlatformBridge.fromString(value)) }

        override var hostname: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "hostname")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "hostname", WebPlatformBridge.fromString(value)) }

        override var port: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "port")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "port", WebPlatformBridge.fromString(value)) }

        override var pathname: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "pathname")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "pathname", WebPlatformBridge.fromString(value)) }

        override var search: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "search")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "search", WebPlatformBridge.fromString(value)) }

        override val searchParams: KNodeUrlSearchParams by lazy {
            BrowserSearchParams(WebPlatformBridge.getProp(raw, "searchParams")!!)
        }

        override var hash: String
            get() = WebPlatformBridge.asString(WebPlatformBridge.getProp(raw, "hash")) ?: ""
            set(value) { WebPlatformBridge.setProp(raw, "hash", WebPlatformBridge.fromString(value)) }

        override fun toString(): String = href
    }

    private class BrowserSearchParams(private val raw: JsAny) : KNodeUrlSearchParams {
        override val size: Int
            get() = WebPlatformBridge.asInt(WebPlatformBridge.getProp(raw, "size")) ?: entries().size

        override fun append(name: String, value: String) {
            WebPlatformBridge.call2(raw, "append", WebPlatformBridge.fromString(name), WebPlatformBridge.fromString(value))
        }

        override fun delete(name: String, value: String?) {
            if (value != null) {
                WebPlatformBridge.call2(raw, "delete", WebPlatformBridge.fromString(name), WebPlatformBridge.fromString(value))
            } else {
                WebPlatformBridge.call1(raw, "delete", WebPlatformBridge.fromString(name))
            }
        }

        override fun get(name: String): String? =
            WebPlatformBridge.asString(WebPlatformBridge.call1(raw, "get", WebPlatformBridge.fromString(name)))

        override fun getAll(name: String): List<String> =
            WebHelpers.toKotlinStringList(WebPlatformBridge.call1(raw, "getAll", WebPlatformBridge.fromString(name)))

        override fun has(name: String, value: String?): Boolean {
            val res = if (value != null) {
                WebPlatformBridge.call2(raw, "has", WebPlatformBridge.fromString(name), WebPlatformBridge.fromString(value))
            } else {
                WebPlatformBridge.call1(raw, "has", WebPlatformBridge.fromString(name))
            }
            return WebPlatformBridge.asBoolean(res) ?: false
        }

        override fun set(name: String, value: String) {
            WebPlatformBridge.call2(raw, "set", WebPlatformBridge.fromString(name), WebPlatformBridge.fromString(value))
        }

        override fun sort() {
            WebPlatformBridge.call0(raw, "sort")
        }

        override fun entries(): List<Pair<String, String>> {
            val g = WebPlatformBridge.globalThisObject()
            val arrayCtor = WebPlatformBridge.getProp(g, "Array")!!
            val pairs = WebPlatformBridge.call1(arrayCtor, "from", WebPlatformBridge.call0(raw, "entries"))
                ?: return emptyList()
            val len = WebPlatformBridge.arrayLength(pairs)
            return List(len) { i ->
                val pair = WebPlatformBridge.arrayGet(pairs, i)!!
                val k = WebPlatformBridge.asString(WebPlatformBridge.arrayGet(pair, 0)) ?: ""
                val v = WebPlatformBridge.asString(WebPlatformBridge.arrayGet(pair, 1)) ?: ""
                k to v
            }
        }

        override fun keys(): List<String> {
            val g = WebPlatformBridge.globalThisObject()
            val arrayCtor = WebPlatformBridge.getProp(g, "Array")!!
            return WebHelpers.toKotlinStringList(
                WebPlatformBridge.call1(arrayCtor, "from", WebPlatformBridge.call0(raw, "keys"))
            )
        }

        override fun values(): List<String> {
            val g = WebPlatformBridge.globalThisObject()
            val arrayCtor = WebPlatformBridge.getProp(g, "Array")!!
            return WebHelpers.toKotlinStringList(
                WebPlatformBridge.call1(arrayCtor, "from", WebPlatformBridge.call0(raw, "values"))
            )
        }

        override fun toString(): String =
            WebPlatformBridge.asString(WebPlatformBridge.call0(raw, "toString")) ?: ""
    }
}
