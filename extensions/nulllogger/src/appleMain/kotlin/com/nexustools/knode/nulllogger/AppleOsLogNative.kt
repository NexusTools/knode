package com.nexustools.knode.nulllogger

internal expect object AppleOsLogNative {
    fun emit(subsystem: String, category: String, logType: UByte, message: String)
}
