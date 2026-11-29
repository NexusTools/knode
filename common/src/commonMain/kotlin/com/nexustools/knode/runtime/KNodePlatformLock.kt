package com.nexustools.knode.runtime

/**
 * Reentrant mutual-exclusion lock implemented per target without external dependencies in `:common`.
 */
expect class KNodePlatformLock() {
    fun <T> withLock(block: () -> T): T
}
