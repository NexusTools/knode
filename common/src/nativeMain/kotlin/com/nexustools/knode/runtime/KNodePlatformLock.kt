@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package com.nexustools.knode.runtime

import kotlin.concurrent.atomics.AtomicInt
import kotlin.native.concurrent.ThreadLocal

private val nativeLockThreadIdMutex = AtomicInt(0)
private var nextNativeLockThreadId: Int = 1

@ThreadLocal
private var currentNativeLockThreadId: Int = 0

private fun currentNativeThreadId(): Int {
    val existing = currentNativeLockThreadId
    if (existing != 0) return existing
    while (!nativeLockThreadIdMutex.compareAndSet(0, 1)) {
        // Spin briefly to allocate a unique thread token.
    }
    val allocated = try {
        val next = nextNativeLockThreadId
        nextNativeLockThreadId = if (next == Int.MAX_VALUE) 1 else next + 1
        next
    } finally {
        nativeLockThreadIdMutex.store(0)
    }
    currentNativeLockThreadId = allocated
    return allocated
}

actual class KNodePlatformLock actual constructor() {
    private val ownerThreadId = AtomicInt(0)
    private var recursionDepth: Int = 0

    actual fun <T> withLock(block: () -> T): T {
        val me = currentNativeThreadId()
        if (ownerThreadId.load() == me) {
            recursionDepth++
            try {
                return block()
            } finally {
                recursionDepth--
            }
        }
        while (!ownerThreadId.compareAndSet(0, me)) {
            // Spin until lock owner releases.
        }
        recursionDepth = 1
        try {
            return block()
        } finally {
            recursionDepth = 0
            ownerThreadId.store(0)
        }
    }
}
