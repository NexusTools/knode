package com.nexustools.knode.js

/**
 * Match result returned by [RegExp.exec].
 */
expect class RegExpMatch {
    val index: Int
    val input: String
    val length: Int

    fun matchAt(index: Int): String?

    fun namedGroup(name: String): String?
}
