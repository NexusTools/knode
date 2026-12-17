@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.system.io

import com.nexustools.knode.loop.knodeMonotonicNanos
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlin.time.Clock

internal actual object KNodeIoPlatformSupport {
    actual fun createBoundedIoDispatcher(maxWorkers: Int): CoroutineDispatcher =
        Dispatchers.IO.limitedParallelism(maxWorkers.coerceAtLeast(1))

    actual fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

    actual fun monotonicNanos(): Long = knodeMonotonicNanos()
}
