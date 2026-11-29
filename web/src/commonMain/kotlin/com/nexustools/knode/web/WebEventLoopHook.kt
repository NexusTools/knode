package com.nexustools.knode.web

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/**
 * Browser event-loop clock and coroutine dispatcher hook for [com.nexustools.knode.loop.KNodeEventLoop].
 */
class WebEventLoopHook(
    private val underlyingDispatcher: CoroutineDispatcher = Dispatchers.Default
) : KNodeEventLoopHook {
    override val defaultDispatcher: CoroutineDispatcher = object : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            underlyingDispatcher.dispatch(context, Runnable {
                block.run()
                val loop = KNodeEventLoop.default
                if (!loop.isRunning) {
                    loop.drainMicrotasks()
                }
            })
        }
    }

    override fun currentTimeMillis(): Long = WebPlatformBridge.currentTimeMillis().toLong()

    override fun monotonicNanos(): Long = (WebPlatformBridge.performanceNow() * 1_000_000.0).toLong()

    override fun wakeUp() = Unit
}
