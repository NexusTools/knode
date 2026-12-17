package com.nexustools.knode.modules.childprocess

internal actual fun readJavaProcessPid(process: Process): Int? =
    try {
        process.pid().toInt()
    } catch (_: UnsupportedOperationException) {
        null
    }
