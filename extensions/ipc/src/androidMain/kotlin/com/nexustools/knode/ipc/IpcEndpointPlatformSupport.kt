package com.nexustools.knode.ipc

internal actual object IpcEndpointPlatformSupport {
    actual fun defaultTransportKind(): String =
        IpcChannelAddress.TRANSPORT_UNIX_SOCKET

    actual fun currentUserScopeTag(): String = "android-app"

    actual fun shortSocketBaseDir(userHash8: String, osHint: String): String =
        "/data/local/tmp/knode-$userHash8"
}
