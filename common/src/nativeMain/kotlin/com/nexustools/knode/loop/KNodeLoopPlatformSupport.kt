@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.loop

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.native.concurrent.ThreadLocal
import kotlin.time.Clock

@ThreadLocal
private var currentNativeEventLoop: KNodeEventLoop? = null

@ThreadLocal
private var currentNativeInternalFrameDepth: Int = 0

internal actual object KNodeLoopPlatformSupport {
    private val defaultHook: KNodeEventLoopHook = object : KNodeEventLoopHook {
        override val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default

        override fun currentTimeMillis(): Long = Clock.System.now().toEpochMilliseconds()

        override fun monotonicNanos(): Long = knodeMonotonicNanos()

        override fun wakeUp() {
            // Loop wait signals handle direct wakeups on native targets without OS linker dependencies.
        }
    }

    actual fun currentLoop(): KNodeEventLoop? = currentNativeEventLoop

    actual fun setCurrentLoop(loop: KNodeEventLoop?) {
        currentNativeEventLoop = loop
    }

    actual fun internalFrameDepth(): Int = currentNativeInternalFrameDepth

    actual fun setInternalFrameDepth(depth: Int) {
        currentNativeInternalFrameDepth = depth.coerceAtLeast(0)
    }

    actual fun createDefaultHook(): KNodeEventLoopHook = defaultHook
}
