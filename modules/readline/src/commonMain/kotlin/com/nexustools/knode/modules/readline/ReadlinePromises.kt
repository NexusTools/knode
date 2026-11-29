package com.nexustools.knode.modules.readline

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions

/**
 * Promise-based `readline/promises` entry point.
 */
object ReadlinePromises {
    fun createInterface(
        options: KNodeReadlineOptions,
        eventLoop: KNodeEventLoop = KNodeEventLoop.current()
    ): ReadlineInterface = ReadlineInterface(options, eventLoop)
}
