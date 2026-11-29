package com.nexustools.knode.ipc

/**
 * Resolved local desktop IPC transport kind and endpoint address (`named-pipe`, `unix-socket`, or `macos-xpc-mach`).
 */
data class IpcChannelAddress(
    val transportKind: String,
    val endpointAddress: String
) {
    companion object {
        const val TRANSPORT_WINDOWS_NAMED_PIPE: String = "named-pipe"
        const val TRANSPORT_UNIX_SOCKET: String = "unix-socket"
        const val TRANSPORT_MACOS_XPC_MACH: String = "macos-xpc-mach"
        const val DEFAULT_NAMESPACE_PREFIX: String = "knode"
        private const val MAX_UNIX_SOCKET_PATH_BYTES: Int = 96

        fun resolveDesktopEndpoint(
            channelName: String,
            runtimeDir: String = "",
            osHint: String = "",
            namespacePrefix: String = DEFAULT_NAMESPACE_PREFIX
        ): IpcChannelAddress {
            val cleanPrefix = IpcHash.sanitizeChannelStem(namespacePrefix.ifBlank { DEFAULT_NAMESPACE_PREFIX })
            val shortPrefix = cleanPrefix.take(8).ifEmpty { DEFAULT_NAMESPACE_PREFIX }
            val cleanChannel = channelName.trim().ifEmpty { "default" }
            val normalizedChannel = cleanChannel.lowercase()
            val normalizedDir = runtimeDir.trim().replace('\\', '/').trimEnd('/').lowercase()
            val userTag = IpcEndpointPlatformSupport.currentUserScopeTag().trim().ifEmpty { "user" }
            val userHash8 = IpcHash.fnv1a64Hex(userTag).take(8)
            val scopeHash16 = IpcHash.fnv1a64Hex("$normalizedChannel|$normalizedDir")

            val transportKind = resolveTransportKind(osHint)
            if (transportKind == TRANSPORT_WINDOWS_NAMED_PIPE) {
                return IpcChannelAddress(
                    transportKind = TRANSPORT_WINDOWS_NAMED_PIPE,
                    endpointAddress = "\\\\.\\pipe\\$shortPrefix.$userHash8.$scopeHash16.ipc"
                )
            }

            val stem = IpcHash.sanitizeChannelStem(cleanChannel)
            val cleanRuntimeUnix = runtimeDir.trim().replace('\\', '/').trimEnd('/')
            val suffix = "$stem-${scopeHash16.take(8)}.sock"
            if (cleanRuntimeUnix.isNotEmpty()) {
                val candidate = "$cleanRuntimeUnix/$suffix"
                if (candidate.encodeToByteArray().size <= MAX_UNIX_SOCKET_PATH_BYTES) {
                    return IpcChannelAddress(
                        transportKind = TRANSPORT_UNIX_SOCKET,
                        endpointAddress = candidate
                    )
                }
            }

            val shortBase = IpcEndpointPlatformSupport.shortSocketBaseDir(userHash8, osHint)
                .trim()
                .replace('\\', '/')
                .trimEnd('/')
                .ifEmpty { "/tmp/$shortPrefix-$userHash8" }
            val fallbackCandidate = "$shortBase/${shortPrefix.first()}-$scopeHash16.sock"
            val finalPath = if (fallbackCandidate.encodeToByteArray().size <= MAX_UNIX_SOCKET_PATH_BYTES) {
                fallbackCandidate
            } else {
                "/tmp/$shortPrefix-$userHash8/${shortPrefix.first()}-$scopeHash16.sock"
            }
            return IpcChannelAddress(
                transportKind = TRANSPORT_UNIX_SOCKET,
                endpointAddress = finalPath
            )
        }

        private fun resolveTransportKind(osHint: String): String {
            val hint = osHint.trim().lowercase()
            if (hint.isNotEmpty()) {
                return when {
                    hint.contains("win") || hint.contains("mingw") -> TRANSPORT_WINDOWS_NAMED_PIPE
                    hint.contains("mac") ||
                        hint.contains("darwin") ||
                        hint.contains("linux") ||
                        hint.contains("unix") ||
                        hint.contains("posix") -> TRANSPORT_UNIX_SOCKET
                    else -> IpcEndpointPlatformSupport.defaultTransportKind()
                }
            }
            return IpcEndpointPlatformSupport.defaultTransportKind()
        }
    }
}
