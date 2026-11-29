package com.nexustools.knode.loop

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Clock, dispatcher, and wakeup provider used by [KNodeEventLoop].
 */
interface KNodeEventLoopHook {
    val defaultDispatcher: CoroutineDispatcher
    fun currentTimeMillis(): Long
    fun monotonicNanos(): Long
    fun wakeUp()
}
