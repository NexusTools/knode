package com.nexustools.knode.modules.timers

/**
 * Iteration result returned by [KNodeTimersInterval.next].
 */
data class KNodeTimersIntervalResult<out T>(
    val value: T?,
    val done: Boolean
)
