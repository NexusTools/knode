package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable

/**
 * Built-in `node:readline` module implementation providing line-buffered [ReadlineInterface],
 * `readline/promises`, cursor/clear ANSI operations, and keypress event parsing.
 */
expect object KNodeReadline : KNodeReadlineModule {
    val promises: ReadlinePromises

    fun emitKeypressEvents(
        stream: KNodeReadable,
        onKeypress: (str: String?, key: KeyEvent) -> Unit
    ): KNodeDisposable
}
