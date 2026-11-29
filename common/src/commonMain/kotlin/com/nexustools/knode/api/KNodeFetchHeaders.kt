package com.nexustools.knode.api

/**
 * WHATWG `Headers` map contract exposed by `fetch`.
 */
interface KNodeFetchHeaders {
    fun append(name: String, value: String)
    fun delete(name: String)
    fun get(name: String): String?
    fun has(name: String): Boolean
    fun set(name: String, value: String)
    fun entries(): List<Pair<String, String>>
    fun keys(): List<String>
    fun values(): List<String>
}
