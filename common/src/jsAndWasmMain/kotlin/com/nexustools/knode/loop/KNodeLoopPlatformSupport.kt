@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.loop

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.time.Clock
import kotlin.time.TimeSource

internal actual class KNodePlatformWaitSignal actual constructor() {
    actual fun signal() {
        // Synchronous wait is non-blocking on JS/Wasm; async wakeups use Channel inside runAsync().
    }

    actual fun awaitMillis(timeoutMs: Long) {
        if (timeoutMs != 0L) {
            throw KNodeUnsupportedCapabilityException(
                capability = "KNodeEventLoop.run(blockingWait)",
                message = "Synchronous blocking wait on future timers is not supported on JS/Wasm; use runAsync() instead."
            )
        }
    }
}

internal actual object KNodeLoopPlatformSupport {
    private val monotonicOrigin = TimeSource.Monotonic.markNow()
    private var currentJsLoop: KNodeEventLoop? = null
    private var currentJsInternalFrameDepth: Int = 0

    actual fun currentLoop(): KNodeEventLoop? = currentJsLoop

    actual fun setCurrentLoop(loop: KNodeEventLoop?) {
        currentJsLoop = loop
    }

    actual fun internalFrameDepth(): Int = currentJsInternalFrameDepth

    actual fun setInternalFrameDepth(depth: Int) {
        currentJsInternalFrameDepth = depth.coerceAtLeast(0)
    }

    actual fun createDefaultHook(): KNodeEventLoopHook = object : KNodeEventLoopHook {
        override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default

        override fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

        override fun monotonicNanos(): Long = monotonicOrigin.elapsedNow().inWholeNanoseconds

        override fun wakeUp() {
            // Single-threaded JS/Wasm scheduling wakes up through runAsync() coroutine dispatch.
        }
    }
}
