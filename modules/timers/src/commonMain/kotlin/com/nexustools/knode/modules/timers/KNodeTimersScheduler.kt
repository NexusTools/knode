package com.nexustools.knode.modules.timers

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise

/**
 * Node.js `timers/promises.scheduler` helper providing `wait` and `yield`.
 */
object KNodeTimersScheduler {
    fun wait(
        delayMs: Long = 0L,
        options: KNodeTimersPromiseOptions = KNodeTimersPromiseOptions(),
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<Unit> = KNodeTimersPromises.setTimeout(delayMs, Unit, options, eventLoop)

    fun yield(
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): KNodePromise<Unit> = KNodeTimersPromises.setImmediate(Unit, KNodeTimersPromiseOptions(), eventLoop)
}
