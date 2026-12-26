package com.nexustools.knode.nulllogger

internal actual object PlatformNullLoggerRelayGuard {
    actual fun enter(): Boolean = PlatformWebRuntime.enterRelayDispatch()

    actual fun exit() = PlatformWebRuntime.exitRelayDispatch()
}
