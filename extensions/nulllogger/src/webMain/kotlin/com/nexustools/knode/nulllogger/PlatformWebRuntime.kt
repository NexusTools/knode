package com.nexustools.knode.nulllogger

internal expect object PlatformWebRuntime {
    val consoleBridge: BrowserConsoleBridge
    fun isBrowserEnvironment(): Boolean
    fun isNodeStdoutTty(): Boolean
    fun writeStdout(text: String)
    fun writeStderr(text: String)
    fun enterRelayDispatch(): Boolean
    fun exitRelayDispatch()
}
