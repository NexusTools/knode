@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlObject
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.unsafeCast

@JsName("URL")
private external class JsNativeURL {
    constructor(url: String)
    constructor(url: String, base: String)

    var href: String
    val origin: String
    var protocol: String
    var username: String
    var password: String
    var host: String
    var hostname: String
    var port: String
    var pathname: String
    var search: String
    val searchParams: dynamic
    var hash: String

    fun toJSON(): String
    override fun toString(): String

    companion object {
        fun canParse(url: String): Boolean
        fun canParse(url: String, base: String): Boolean
    }
}

actual class URL private constructor(
    internal val raw: JsAny
) : KNodeUrlObject {
    private val native: JsNativeURL = raw.unsafeCast<JsNativeURL>()

    actual constructor(url: String, base: String?) : this(createRaw(url, base))

    actual override var href: String
        get() = native.href
        set(value) {
            try {
                native.href = value
            } catch (t: Throwable) {
                throw TypeError(t.message ?: "Invalid URL", cause = t)
            }
        }

    actual override val origin: String get() = native.origin

    actual override var protocol: String
        get() = native.protocol
        set(value) {
            native.protocol = value
        }

    actual override var username: String
        get() = native.username
        set(value) {
            native.username = value
        }

    actual override var password: String
        get() = native.password
        set(value) {
            native.password = value
        }

    actual override var host: String
        get() = native.host
        set(value) {
            native.host = value
        }

    actual override var hostname: String
        get() = native.hostname
        set(value) {
            native.hostname = value
        }

    actual override var port: String
        get() = native.port
        set(value) {
            native.port = value
        }

    actual override var pathname: String
        get() = native.pathname
        set(value) {
            native.pathname = value
        }

    actual override var search: String
        get() = native.search
        set(value) {
            native.search = value
        }

    actual override val searchParams: URLSearchParams =
        URLSearchParams.wrapRaw((native.searchParams as Any).unsafeCast<JsAny>())

    actual override var hash: String
        get() = native.hash
        set(value) {
            native.hash = value
        }

    actual fun toJSON(): String = native.toJSON()

    actual override fun toString(): String = native.toString()

    actual companion object {
        internal fun wrapRaw(raw: JsAny): URL = URL(raw)

        actual fun canParse(url: String, base: String?): Boolean =
            if (base == null) JsNativeURL.canParse(url) else JsNativeURL.canParse(url, base)

        private fun createRaw(url: String, base: String?): JsAny {
            try {
                val u = if (base == null) JsNativeURL(url) else JsNativeURL(url, base)
                return (u as Any).unsafeCast<JsAny>()
            } catch (t: Throwable) {
                throw TypeError(t.message ?: "Invalid URL: $url", cause = t)
            }
        }
    }
}
