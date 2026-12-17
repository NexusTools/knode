package com.nexustools.knode.ipc

import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

internal actual object IpcPlatformExtensionInfo {
    actual val isSupported: Boolean
        get() = KNodeModuleRegistry.isRegistered(KNodeModuleId.NET) && KNodeProcess.platform != "browser"

    actual val backendName: String
        get() = if (isSupported) "Node.js IPC (node:net)" else "Browser (Unsupported)"
}
