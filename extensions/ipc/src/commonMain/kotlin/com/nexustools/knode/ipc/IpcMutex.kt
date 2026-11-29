package com.nexustools.knode.ipc

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Lightweight cross-platform mutual exclusion lock backed by [KNodePlatformLock].
 */
internal class IpcMutex {
    private val delegate = KNodePlatformLock()

    fun <T> withLock(block: () -> T): T = delegate.withLock(block)
}
