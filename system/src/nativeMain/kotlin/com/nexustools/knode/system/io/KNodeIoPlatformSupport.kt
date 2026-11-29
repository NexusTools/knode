@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.system.io

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlin.time.Clock
import kotlin.time.TimeSource

internal actual object KNodeIoPlatformSupport {
    private val monotonicOrigin = TimeSource.Monotonic.markNow()

    actual fun createBoundedIoDispatcher(maxWorkers: Int): CoroutineDispatcher =
        Dispatchers.IO.limitedParallelism(maxWorkers.coerceAtLeast(1))

    actual fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

    actual fun monotonicNanos(): Long = monotonicOrigin.elapsedNow().inWholeNanoseconds
}
