package com.nexustools.knode.ipc

import platform.posix.geteuid

internal actual object IpcEndpointPlatformSupport {
    actual fun defaultTransportKind(): String =
        IpcChannelAddress.TRANSPORT_UNIX_SOCKET

    actual fun currentUserScopeTag(): String =
        geteuid().toString()

    actual fun shortSocketBaseDir(userHash8: String, osHint: String): String =
        "/tmp/knode-$userHash8"
}
