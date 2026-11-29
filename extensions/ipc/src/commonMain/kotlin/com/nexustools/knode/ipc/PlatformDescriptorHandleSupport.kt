package com.nexustools.knode.ipc

/**
 * Low-level OS handle/descriptor lifecycle operations backing [IpcDescriptorHandle].
 */
internal expect object PlatformDescriptorHandleSupport {
    fun defaultKind(): IpcDescriptorHandle.Kind
    fun duplicateLocal(kind: IpcDescriptorHandle.Kind, rawHandle: Long): Long
    fun closeDescriptor(kind: IpcDescriptorHandle.Kind, rawHandle: Long)
}
