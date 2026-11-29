package com.nexustools.knode.ipc

import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Cross-platform transferable OS file descriptor or Win32 handle received or sent across local IPC
 * (`SCM_RIGHTS` ancillary data on Linux/macOS or `DuplicateHandle` on Windows).
 */
@OptIn(ExperimentalAtomicApi::class)
class IpcDescriptorHandle(
    val rawHandle: Long,
    val kind: Kind = PlatformDescriptorHandleSupport.defaultKind(),
    val ownsHandle: Boolean = true,
    val metadata: Map<String, String> = emptyMap()
) {
    enum class Kind {
        POSIX_FD,
        WIN32_HANDLE
    }

    private val closedFlag = AtomicBoolean(!isRawValid(kind, rawHandle))

    val isClosed: Boolean
        get() = closedFlag.load()

    val isValid: Boolean
        get() = !isClosed && isRawValid(kind, rawHandle)

    /**
     * Releases ownership of [rawHandle] to the caller without closing the underlying OS handle.
     */
    fun detach(): Long {
        closedFlag.store(true)
        return rawHandle
    }

    /**
     * Duplicates this descriptor within the current process if supported by the OS.
     */
    fun duplicate(metadata: Map<String, String> = this.metadata): IpcDescriptorHandle {
        if (!isValid) {
            throw IpcException("Cannot duplicate invalid or closed descriptor handle.", code = "EBADF")
        }
        val dup = PlatformDescriptorHandleSupport.duplicateLocal(kind, rawHandle)
        return IpcDescriptorHandle(rawHandle = dup, kind = kind, ownsHandle = true, metadata = metadata)
    }

    /**
     * Closes the underlying OS descriptor/handle if [ownsHandle] is `true`.
     */
    fun close() {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        if (ownsHandle && isRawValid(kind, rawHandle)) {
            PlatformDescriptorHandleSupport.closeDescriptor(kind, rawHandle)
        }
    }

    private fun isRawValid(kind: Kind, value: Long): Boolean = when (kind) {
        Kind.POSIX_FD -> value >= 0L
        Kind.WIN32_HANDLE -> value != 0L && value != -1L && value != 0xFFFFFFFFL
    }
}
