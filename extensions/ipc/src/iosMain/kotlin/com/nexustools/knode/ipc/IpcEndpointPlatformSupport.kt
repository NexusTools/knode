package com.nexustools.knode.ipc

internal actual object IpcEndpointPlatformSupport {
    actual fun defaultTransportKind(): String =
        IpcChannelAddress.TRANSPORT_UNIX_SOCKET

    actual fun currentUserScopeTag(): String = "ios-mobile"

    actual fun shortSocketBaseDir(userHash8: String, osHint: String): String =
        "/tmp/knode-$userHash8"
}
