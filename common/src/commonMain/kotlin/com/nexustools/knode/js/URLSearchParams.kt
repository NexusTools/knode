package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlSearchParams

/**
 * WHATWG `URLSearchParams` built-in class.
 */
expect class URLSearchParams : KNodeUrlSearchParams {
    constructor(init: String = "")
    constructor(init: Map<String, String>)
    constructor(init: List<Pair<String, String>>)

    override val size: Int

    override fun append(name: String, value: String)
    override fun delete(name: String, value: String?)
    override fun get(name: String): String?
    override fun getAll(name: String): List<String>
    override fun has(name: String, value: String?): Boolean
    override fun set(name: String, value: String)
    override fun sort()
    override fun entries(): List<Pair<String, String>>
    override fun keys(): List<String>
    override fun values(): List<String>
    override fun toString(): String
}
