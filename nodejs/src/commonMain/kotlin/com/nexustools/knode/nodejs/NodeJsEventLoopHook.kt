package com.nexustools.knode.nodejs

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeEventLoopHook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlin.coroutines.CoroutineContext

/**
 * [KNodeEventLoopHook] backed by Node.js `Date.now()` and `process.hrtime.bigint()`.
 */
class NodeJsEventLoopHook(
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

    override fun currentTimeMillis(): Long = NodeJsModuleBridge.currentTimeMillis().toLong()

    override fun monotonicNanos(): Long = NodeJsModuleBridge.hrtimeNanos().toLong()

    override fun wakeUp() {
        // Node.js libuv loop handles asynchronous wakeup automatically.
    }
}
