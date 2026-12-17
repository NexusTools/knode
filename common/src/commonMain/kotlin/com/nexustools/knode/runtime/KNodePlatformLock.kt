package com.nexustools.knode.runtime

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

/**
 * Reentrant mutual-exclusion lock implemented per target without external dependencies in `:common`.
 */
class KNodePlatformLock {
    @PublishedApi
    internal val handle: Any? = createPlatformLockHandle()

    @OptIn(ExperimentalContracts::class)
    inline fun <T> withLock(block: () -> T): T {
        contract {
            callsInPlace(block, InvocationKind.EXACTLY_ONCE)
        }
        lockPlatformHandle(handle)
        try {
            return block()
        } finally {
            unlockPlatformHandle(handle)
        }
    }
}
