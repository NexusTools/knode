@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlObject
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.JsException

@JsFun("(u, b) => b !== null ? new globalThis.URL(u, b) : new globalThis.URL(u)")
private external fun wNewUrl(u: String, b: String?): JsAny

@JsFun("(u, b) => b !== null ? globalThis.URL.canParse(u, b) : globalThis.URL.canParse(u)")
private external fun wCanParseUrl(u: String, b: String?): Boolean

@JsFun("(u) => u.href")
private external fun wUrlGetHref(u: JsAny): String

@JsFun("(u, v) => { u.href = v; }")
private external fun wUrlSetHref(u: JsAny, v: String)

@JsFun("(u) => u.origin")
private external fun wUrlOrigin(u: JsAny): String

@JsFun("(u) => u.protocol")
private external fun wUrlGetProtocol(u: JsAny): String

@JsFun("(u, v) => { u.protocol = v; }")
private external fun wUrlSetProtocol(u: JsAny, v: String)

@JsFun("(u) => u.username")
private external fun wUrlGetUsername(u: JsAny): String

@JsFun("(u, v) => { u.username = v; }")
private external fun wUrlSetUsername(u: JsAny, v: String)

@JsFun("(u) => u.password")
private external fun wUrlGetPassword(u: JsAny): String

@JsFun("(u, v) => { u.password = v; }")
private external fun wUrlSetPassword(u: JsAny, v: String)

@JsFun("(u) => u.host")
private external fun wUrlGetHost(u: JsAny): String

@JsFun("(u, v) => { u.host = v; }")
private external fun wUrlSetHost(u: JsAny, v: String)

@JsFun("(u) => u.hostname")
private external fun wUrlGetHostname(u: JsAny): String

@JsFun("(u, v) => { u.hostname = v; }")
private external fun wUrlSetHostname(u: JsAny, v: String)

@JsFun("(u) => u.port")
private external fun wUrlGetPort(u: JsAny): String

@JsFun("(u, v) => { u.port = v; }")
private external fun wUrlSetPort(u: JsAny, v: String)

@JsFun("(u) => u.pathname")
private external fun wUrlGetPathname(u: JsAny): String

@JsFun("(u, v) => { u.pathname = v; }")
private external fun wUrlSetPathname(u: JsAny, v: String)

@JsFun("(u) => u.search")
private external fun wUrlGetSearch(u: JsAny): String

@JsFun("(u, v) => { u.search = v; }")
private external fun wUrlSetSearch(u: JsAny, v: String)

@JsFun("(u) => u.searchParams")
private external fun wUrlSearchParams(u: JsAny): JsAny

@JsFun("(u) => u.hash")
private external fun wUrlGetHash(u: JsAny): String

@JsFun("(u, v) => { u.hash = v; }")
private external fun wUrlSetHash(u: JsAny, v: String)

@JsFun("(u) => u.toJSON()")
private external fun wUrlToJson(u: JsAny): String

@JsFun("(u) => u.toString()")
private external fun wUrlToString(u: JsAny): String

actual class URL private constructor(
    internal val raw: JsAny
) : KNodeUrlObject {
    actual constructor(url: String, base: String?) : this(createRaw(url, base))

    actual override var href: String
        get() = wUrlGetHref(raw)
        set(value) {
            try {
                wUrlSetHref(raw, value)
            } catch (ex: JsException) {
                throw KNodeJsInterop.mapJsException(ex, "ERR_TYPE_ERROR")
            }
        }

    actual override val origin: String get() = wUrlOrigin(raw)

    actual override var protocol: String
        get() = wUrlGetProtocol(raw)
        set(value) = wUrlSetProtocol(raw, value)

    actual override var username: String
        get() = wUrlGetUsername(raw)
        set(value) = wUrlSetUsername(raw, value)

    actual override var password: String
        get() = wUrlGetPassword(raw)
        set(value) = wUrlSetPassword(raw, value)

    actual override var host: String
        get() = wUrlGetHost(raw)
        set(value) = wUrlSetHost(raw, value)

    actual override var hostname: String
        get() = wUrlGetHostname(raw)
        set(value) = wUrlSetHostname(raw, value)

    actual override var port: String
        get() = wUrlGetPort(raw)
        set(value) = wUrlSetPort(raw, value)

    actual override var pathname: String
        get() = wUrlGetPathname(raw)
        set(value) = wUrlSetPathname(raw, value)

    actual override var search: String
        get() = wUrlGetSearch(raw)
        set(value) = wUrlSetSearch(raw, value)

    actual override val searchParams: URLSearchParams = URLSearchParams.wrapRaw(wUrlSearchParams(raw))

    actual override var hash: String
        get() = wUrlGetHash(raw)
        set(value) = wUrlSetHash(raw, value)

    actual fun toJSON(): String = wUrlToJson(raw)

    actual override fun toString(): String = wUrlToString(raw)

    actual companion object {
        internal fun wrapRaw(raw: JsAny): URL = URL(raw)

        actual fun canParse(url: String, base: String?): Boolean = wCanParseUrl(url, base)

        private fun createRaw(url: String, base: String?): JsAny =
            try {
                wNewUrl(url, base)
            } catch (ex: JsException) {
                throw KNodeJsInterop.mapJsException(ex, "ERR_TYPE_ERROR")
            }
    }
}
