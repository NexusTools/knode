package com.nexustools.knode.js

/**
 * ECMA-262 `RegExp` built-in class.
 */
expect class RegExp(pattern: String, flags: String = "") {
    val source: String
    val flags: String
    val global: Boolean
    val ignoreCase: Boolean
    val multiline: Boolean
    val dotAll: Boolean
    val unicode: Boolean
    val sticky: Boolean
    var lastIndex: Int

    fun test(str: String): Boolean

    fun exec(str: String): RegExpMatch?

    override fun toString(): String
}
