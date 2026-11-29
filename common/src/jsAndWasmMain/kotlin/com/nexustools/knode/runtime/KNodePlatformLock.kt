package com.nexustools.knode.runtime

actual class KNodePlatformLock actual constructor() {
    actual fun <T> withLock(block: () -> T): T = block()
}
