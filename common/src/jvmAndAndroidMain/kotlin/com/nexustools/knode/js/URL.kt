package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlObject

actual class URL actual constructor(url: String, base: String?) : KNodeUrlObject {
    private var state: WhatwgUrlState = WhatwgUrlState.parse(url, base)

    actual override val searchParams: URLSearchParams = URLSearchParams(state)

    actual override var href: String
        get() = state.href
        set(value) {
            val next = WhatwgUrlState.parse(value)
            state.protocol = next.protocol
            state.username = next.username
            state.password = next.password
            state.hostname = next.hostname
            state.port = next.port
            state.pathname = next.pathname
            state.search = next.search
            state.hash = next.hash
            searchParams.syncFromUrl()
        }

    actual override val origin: String get() = state.origin

    actual override var protocol: String
        get() = state.protocol
        set(value) {
            val clean = value.trimEnd(':').lowercase()
            if (clean.isNotEmpty()) state.protocol = "$clean:"
        }

    actual override var username: String
        get() = state.username
        set(value) {
            if (state.hasAuthority) state.username = value
        }

    actual override var password: String
        get() = state.password
        set(value) {
            if (state.hasAuthority) state.password = value
        }

    actual override var host: String
        get() = state.host
        set(value) {
            if (!state.hasAuthority) return
            val parsed = WhatwgUrlState.parse("${state.protocol}//$value${state.pathname}")
            state.hostname = parsed.hostname
            state.port = parsed.port
        }

    actual override var hostname: String
        get() = state.hostname
        set(value) {
            if (!state.hasAuthority || value.isEmpty()) return
            state.hostname = value.lowercase()
        }

    actual override var port: String
        get() = state.port
        set(value) {
            if (!state.hasAuthority) return
            val num = value.toIntOrNull()
            if (value.isEmpty()) {
                state.port = ""
            } else if (num != null && num in 0..65535) {
                val scheme = state.protocol.removeSuffix(":")
                state.port = if (WhatwgUrlState.defaultPortFor(scheme) == num.toString()) "" else num.toString()
            }
        }

    actual override var pathname: String
        get() = state.pathname
        set(value) {
            state.pathname = if (state.hasAuthority) WhatwgUrlState.normalizePath(value) else value
        }

    actual override var search: String
        get() = state.search
        set(value) {
            state.search = WhatwgUrlState.encodeQuery(value)
            searchParams.syncFromUrl()
        }

    actual override var hash: String
        get() = state.hash
        set(value) {
            state.hash = WhatwgUrlState.encodeFragment(value)
        }

    actual fun toJSON(): String = href

    actual override fun toString(): String = href

    actual companion object {
        actual fun canParse(url: String, base: String?): Boolean =
            WhatwgUrlState.canParse(url, base)
    }
}
