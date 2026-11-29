package com.nexustools.knode.ipc

import com.nexustools.knode.runtime.KNodeProcess

internal actual object IpcEndpointPlatformSupport {
    private fun isWin32Platform(): Boolean =
        KNodeProcess.platform.trim().lowercase().let { it == "win32" || it.contains("win") }

    actual fun defaultTransportKind(): String =
        if (isWin32Platform()) {
            IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE
        } else {
            IpcChannelAddress.TRANSPORT_UNIX_SOCKET
        }

    actual fun currentUserScopeTag(): String =
        KNodeProcess.env["USERNAME"]?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: KNodeProcess.env["USER"]?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: "user"

    actual fun shortSocketBaseDir(userHash8: String, osHint: String): String {
        val hint = osHint.trim().lowercase()
        if (hint.contains("mac") || hint.contains("darwin")) {
            return "/tmp/knode-$userHash8"
        }
        val xdg = KNodeProcess.env["XDG_RUNTIME_DIR"]?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (xdg != null && "$xdg/knode-$userHash8".encodeToByteArray().size <= 68) {
            return "$xdg/knode-$userHash8"
        }
        val tmp = KNodeProcess.env["TMPDIR"]?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (tmp != null && "$tmp/knode-$userHash8".encodeToByteArray().size <= 68) {
            return "$tmp/knode-$userHash8"
        }
        return "/tmp/knode-$userHash8"
    }
}
