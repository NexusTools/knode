package com.nexustools.knode.ipc

import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal actual object IpcPlatformExtensionInfo {
    actual val isSupported: Boolean
        get() = KNodeModuleRegistry.isRegistered(KNodeModuleId.NET)

    actual val backendName: String
        get() = if (isSupported) "Node.js IPC (node:net)" else "Browser (Unsupported)"
}
