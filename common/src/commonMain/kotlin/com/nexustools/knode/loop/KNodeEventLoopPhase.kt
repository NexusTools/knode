package com.nexustools.knode.loop

/**
 * The six libuv-aligned phases executed on each iteration of [KNodeEventLoop].
 */
enum class KNodeEventLoopPhase {
    TIMERS,
    PENDING_CALLBACKS,
    IDLE_PREPARE,
    POLL,
    CHECK,
    CLOSE_CALLBACKS
}
