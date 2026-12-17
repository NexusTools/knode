package com.nexustools.knode.modules.v8

internal expect object NativeMemoryLimit {
    fun queryLimitBytes(): Long
}
