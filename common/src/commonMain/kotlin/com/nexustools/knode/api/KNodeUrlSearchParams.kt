package com.nexustools.knode.api

/**
 * Mutable WHATWG `URLSearchParams` contract exposed by `url`.
 */
interface KNodeUrlSearchParams {
    val size: Int

    fun append(name: String, value: String)
    fun delete(name: String, value: String? = null)
    fun get(name: String): String?
    fun getAll(name: String): List<String>
    fun has(name: String, value: String? = null): Boolean
    fun set(name: String, value: String)
    fun sort()
    fun entries(): List<Pair<String, String>>
    fun keys(): List<String>
    fun values(): List<String>
}
