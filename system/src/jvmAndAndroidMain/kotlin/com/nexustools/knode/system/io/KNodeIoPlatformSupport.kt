@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.nexustools.knode.system.io

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual object KNodeIoPlatformSupport {
    actual fun createBoundedIoDispatcher(maxWorkers: Int): CoroutineDispatcher =
        Dispatchers.IO.limitedParallelism(maxWorkers.coerceAtLeast(1))

    actual fun currentTimeMillis(): Long = System.currentTimeMillis()

    actual fun monotonicNanos(): Long = System.nanoTime()
}
