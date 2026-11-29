@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import kotlinx.cinterop.toKString
import platform.posix.getenv
import platform.posix.geteuid

internal actual object IpcEndpointPlatformSupport {
    actual fun defaultTransportKind(): String =
        IpcChannelAddress.TRANSPORT_UNIX_SOCKET

    actual fun currentUserScopeTag(): String =
        geteuid().toString()

    actual fun shortSocketBaseDir(userHash8: String, osHint: String): String {
        val hint = osHint.trim().lowercase()
        if (hint.contains("mac") || hint.contains("darwin")) {
            return "/tmp/knode-$userHash8"
        }
        val xdg = getenv("XDG_RUNTIME_DIR")?.toKString()?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (xdg != null && "$xdg/knode-$userHash8".encodeToByteArray().size <= 68) {
            return "$xdg/knode-$userHash8"
        }
        return "/tmp/knode-$userHash8"
    }
}
