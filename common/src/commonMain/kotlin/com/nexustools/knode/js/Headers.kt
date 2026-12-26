package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeFetchHeaders

/**
 * WHATWG `Headers` built-in class.
 */
expect class Headers : KNodeFetchHeaders {
    constructor()
    constructor(init: Map<String, String>)
    constructor(init: List<Pair<String, String>>)

    override fun append(name: String, value: String)
    override fun delete(name: String)
    override fun get(name: String): String?
    override fun has(name: String): Boolean
    override fun set(name: String, value: String)
    override fun entries(): List<Pair<String, String>>
    override fun keys(): List<String>
    override fun values(): List<String>
    fun getSetCookie(): List<String>
}
