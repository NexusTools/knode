package com.nexustools.knode.nulllogger

import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var nativeInRelayDispatch: Boolean = false

internal actual object PlatformNullLoggerRelayGuard {
    actual fun enter(): Boolean {
        if (nativeInRelayDispatch) return false
        nativeInRelayDispatch = true
        return true
    }

    actual fun exit() {
        nativeInRelayDispatch = false
    }
}
