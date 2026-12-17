package com.nexustools.knode.runtime

import java.util.concurrent.locks.ReentrantLock

@PublishedApi
internal actual fun createPlatformLockHandle(): Any? = ReentrantLock()

@PublishedApi
internal actual fun lockPlatformHandle(handle: Any?) {
    (handle as ReentrantLock).lock()
}

@PublishedApi
internal actual fun unlockPlatformHandle(handle: Any?) {
    (handle as ReentrantLock).unlock()
}
