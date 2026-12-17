package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable

/**
 * Native/JVM `node:readline` implementation backed by [DefaultReadlineModule].
 */
actual object KNodeReadline : KNodeReadlineModule by DefaultReadlineModule {
    actual val promises: ReadlinePromises
        get() = ReadlinePromises

    actual fun emitKeypressEvents(
        stream: KNodeReadable,
        onKeypress: (str: String?, key: KeyEvent) -> Unit
    ): KNodeDisposable = DefaultReadlineModule.emitKeypressEvents(stream, onKeypress)
}
