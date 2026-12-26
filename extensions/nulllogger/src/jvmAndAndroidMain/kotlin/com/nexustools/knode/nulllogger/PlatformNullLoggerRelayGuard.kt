package com.nexustools.knode.nulllogger

internal actual object PlatformNullLoggerRelayGuard {
    private val inRelay = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    actual fun enter(): Boolean {
        if (inRelay.get()) return false
        inRelay.set(true)
        return true
    }

    actual fun exit() {
        inRelay.set(false)
    }
}
