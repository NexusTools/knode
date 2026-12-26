package com.nexustools.knode.js

import com.nexustools.knode.api.KNodeUrlObject

/**
 * WHATWG `URL` built-in class.
 */
expect class URL(url: String, base: String? = null) : KNodeUrlObject {
    override var href: String
    override val origin: String
    override var protocol: String
    override var username: String
    override var password: String
    override var host: String
    override var hostname: String
    override var port: String
    override var pathname: String
    override var search: String
    override val searchParams: URLSearchParams
    override var hash: String

    fun toJSON(): String
    override fun toString(): String

    companion object {
        fun canParse(url: String, base: String? = null): Boolean
    }
}
