package com.nexustools.knode.js

actual class RegExp actual constructor(pattern: String, flags: String) {
    private val engine = SystemRegExpEngine(pattern, flags)

    actual val source: String get() = engine.source
    actual val flags: String get() = engine.flags
    actual val global: Boolean get() = engine.global
    actual val ignoreCase: Boolean get() = engine.ignoreCase
    actual val multiline: Boolean get() = engine.multiline
    actual val dotAll: Boolean get() = engine.dotAll
    actual val unicode: Boolean get() = engine.unicode
    actual val sticky: Boolean get() = engine.sticky

    actual var lastIndex: Int
        get() = engine.lastIndex
        set(value) {
            engine.lastIndex = value
        }

    actual fun test(str: String): Boolean = engine.test(str)

    actual fun exec(str: String): RegExpMatch? = engine.exec(str)?.let { RegExpMatch(it) }

    actual override fun toString(): String = "/$source/$flags"
}
