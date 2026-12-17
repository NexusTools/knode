package com.nexustools.knode.modules.timers

import com.nexustools.knode.api.KNodeTimersModule

/**
 * Native/JVM `node:timers` implementation backed by [DefaultTimersModule].
 */
actual object KNodeTimers : KNodeTimersModule by DefaultTimersModule {
    actual val promises: KNodeTimersPromises
        get() = KNodeTimersPromises
}
