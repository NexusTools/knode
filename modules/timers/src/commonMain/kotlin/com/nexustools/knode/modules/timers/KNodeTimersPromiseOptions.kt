package com.nexustools.knode.modules.timers

import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Options controlling abort cancellation and event-loop ref behavior for `timers/promises`.
 */
data class KNodeTimersPromiseOptions(
    val signal: KNodeAbortSignal? = null,
    val ref: Boolean = true
)
