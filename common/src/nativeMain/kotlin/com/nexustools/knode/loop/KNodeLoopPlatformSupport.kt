@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.loop

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.native.concurrent.ThreadLocal
import kotlin.time.Clock
import kotlin.time.TimeSource

@ThreadLocal
private var currentNativeEventLoop: KNodeEventLoop? = null

@ThreadLocal
private var currentNativeInternalFrameDepth: Int = 0

internal actual class KNodePlatformWaitSignal actual constructor() {
    private val channel = Channel<Unit>(Channel.CONFLATED)

    actual fun signal() {
        channel.trySend(Unit)
    }

    actual fun awaitMillis(timeoutMs: Long) {
        if (timeoutMs == 0L) return
        if (timeoutMs < 0L) {
            runBlocking {
                channel.receive()
            }
            return
        }
        runBlocking {
            withTimeoutOrNull(timeoutMs) {
                channel.receive()
            }
        }
    }
}

internal actual object KNodeLoopPlatformSupport {
    private val monotonicOrigin = TimeSource.Monotonic.markNow()

    actual fun currentLoop(): KNodeEventLoop? = currentNativeEventLoop

    actual fun setCurrentLoop(loop: KNodeEventLoop?) {
        currentNativeEventLoop = loop
    }

    actual fun internalFrameDepth(): Int = currentNativeInternalFrameDepth

    actual fun setInternalFrameDepth(depth: Int) {
        currentNativeInternalFrameDepth = depth.coerceAtLeast(0)
    }

    actual fun createDefaultHook(): KNodeEventLoopHook = object : KNodeEventLoopHook {
        override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default

        override fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

        override fun monotonicNanos(): Long = monotonicOrigin.elapsedNow().inWholeNanoseconds

        override fun wakeUp() {
            // Loop wait signals handle direct wakeups on native targets without OS linker dependencies.
        }
    }
}
