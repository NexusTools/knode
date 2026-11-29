package com.nexustools.knode.runtime

import java.util.concurrent.locks.ReentrantLock

actual class KNodePlatformLock actual constructor() {
    private val delegate = ReentrantLock()

    actual fun <T> withLock(block: () -> T): T {
        delegate.lock()
        try {
            return block()
        } finally {
            delegate.unlock()
        }
    }
}
