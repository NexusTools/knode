package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlSearchParams

actual class URLSearchParams private constructor(
    private val boundUrl: WhatwgUrlState?,
    initialEntries: MutableList<Pair<String, String>>
) : KNodeUrlSearchParams {
    private val pairs: MutableList<Pair<String, String>> = initialEntries

    internal constructor(boundUrl: WhatwgUrlState) : this(
        boundUrl,
        WhatwgUrlState.parseQueryString(boundUrl.search)
    )

    actual constructor(init: String) : this(null, WhatwgUrlState.parseQueryString(init))

    actual constructor(init: Map<String, String>) : this(
        null,
        init.entries.mapTo(mutableListOf()) { it.key to it.value }
    )

    actual constructor(init: List<Pair<String, String>>) : this(null, init.toMutableList())

    actual override val size: Int get() = pairs.size

    actual override fun append(name: String, value: String) {
        pairs.add(name to value)
        syncToUrl()
    }

    actual override fun delete(name: String, value: String?) {
        if (value == null) {
            pairs.removeAll { it.first == name }
        } else {
            pairs.removeAll { it.first == name && it.second == value }
        }
        syncToUrl()
    }

    actual override fun get(name: String): String? = pairs.firstOrNull { it.first == name }?.second

    actual override fun getAll(name: String): List<String> = pairs.filter { it.first == name }.map { it.second }

    actual override fun has(name: String, value: String?): Boolean =
        if (value == null) pairs.any { it.first == name } else pairs.any { it.first == name && it.second == value }

    actual override fun set(name: String, value: String) {
        var replaced = false
        val updated = mutableListOf<Pair<String, String>>()
        for (pair in pairs) {
            if (pair.first == name) {
                if (!replaced) {
                    updated.add(name to value)
                    replaced = true
                }
            } else {
                updated.add(pair)
            }
        }
        if (!replaced) updated.add(name to value)
        pairs.clear()
        pairs.addAll(updated)
        syncToUrl()
    }

    actual override fun sort() {
        pairs.sortBy { it.first }
        syncToUrl()
    }

    actual override fun entries(): List<Pair<String, String>> = pairs.toList()

    actual override fun keys(): List<String> = pairs.map { it.first }

    actual override fun values(): List<String> = pairs.map { it.second }

    actual override fun toString(): String = WhatwgUrlState.serializeQueryPairs(pairs)

    internal fun syncFromUrl() {
        val url = boundUrl ?: return
        pairs.clear()
        pairs.addAll(WhatwgUrlState.parseQueryString(url.search))
    }

    private fun syncToUrl() {
        val url = boundUrl ?: return
        val s = toString()
        url.search = if (s.isEmpty()) "" else "?$s"
    }
}
