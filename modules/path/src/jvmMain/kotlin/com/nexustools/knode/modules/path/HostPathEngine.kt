package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule

internal fun selectJvmHostPathEngine(osName: String): KNodePathModule =
    if (osName.contains("win", ignoreCase = true)) Win32PathEngine else PosixPathEngine

private val cachedHostPathEngine: KNodePathModule =
    selectJvmHostPathEngine(System.getProperty("os.name").orEmpty())

internal actual val hostPathEngine: KNodePathModule
    get() = cachedHostPathEngine
