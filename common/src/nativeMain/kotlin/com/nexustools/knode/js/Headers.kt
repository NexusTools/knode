package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeFetchHeaders

actual class Headers private constructor(
    private val state: SystemHeadersState
) : KNodeFetchHeaders {
    actual constructor() : this(SystemHeadersState())

    actual constructor(init: Map<String, String>) : this(SystemHeadersState()) {
        for ((k, v) in init) state.append(k, v)
    }

    actual constructor(init: List<Pair<String, String>>) : this(SystemHeadersState()) {
        for ((k, v) in init) state.append(k, v)
    }

    actual override fun append(name: String, value: String) = state.append(name, value)
    actual override fun delete(name: String) = state.delete(name)
    actual override fun get(name: String): String? = state.get(name)
    actual override fun has(name: String): Boolean = state.has(name)
    actual override fun set(name: String, value: String) = state.set(name, value)
    actual override fun entries(): List<Pair<String, String>> = state.entries()
    actual override fun keys(): List<String> = state.keys()
    actual override fun values(): List<String> = state.values()
    actual fun getSetCookie(): List<String> = state.getSetCookie()
}
