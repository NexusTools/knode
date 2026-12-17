package com.nexustools.knode.modules.timers

import com.nexustools.knode.api.KNodeTimersModule

/**
 * Built-in `node:timers` module implementation backed by [KNodeEventLoop] or a registered
 * JS/Node runtime.
 */
expect object KNodeTimers : KNodeTimersModule {
    val promises: KNodeTimersPromises
}
