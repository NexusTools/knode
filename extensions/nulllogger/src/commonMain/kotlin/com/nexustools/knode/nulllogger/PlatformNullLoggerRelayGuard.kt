package com.nexustools.knode.nulllogger

/**
 * Per-thread re-entrancy guard preventing recursive [NullLoggerRelay] invocation loops.
 */
internal expect object PlatformNullLoggerRelayGuard {
    fun enter(): Boolean

    fun exit()
}
