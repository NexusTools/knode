package com.nexustools.knode.js

actual class RegExpMatch internal constructor(
    private val data: SystemRegExpMatchData
) {
    actual val index: Int get() = data.index
    actual val input: String get() = data.input
    actual val length: Int get() = data.groups.size

    actual fun matchAt(index: Int): String? =
        if (index in 0 until data.groups.size) data.groups[index] else null

    actual fun namedGroup(name: String): String? = data.namedGroups[name]
}
