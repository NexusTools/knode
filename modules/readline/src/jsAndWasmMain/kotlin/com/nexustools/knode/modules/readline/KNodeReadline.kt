package com.nexustools.knode.modules.readline

import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:readline` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultReadlineModule].
 */
actual object KNodeReadline : KNodeReadlineModule {
    actual val promises: ReadlinePromises
        get() = ReadlinePromises

    private fun target(): KNodeReadlineModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.READLINE)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.READLINE)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeReadlineModule
        } else {
            DefaultReadlineModule
        }
    }

    override fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface =
        target().createInterface(options)

    override fun clearLine(stream: KNodeWritable, dir: Int): Boolean =
        target().clearLine(stream, dir)

    override fun clearScreenDown(stream: KNodeWritable): Boolean =
        target().clearScreenDown(stream)

    override fun cursorTo(stream: KNodeWritable, x: Int, y: Int?): Boolean =
        target().cursorTo(stream, x, y)

    override fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean =
        target().moveCursor(stream, dx, dy)

    actual fun emitKeypressEvents(
        stream: KNodeReadable,
        onKeypress: (str: String?, key: KeyEvent) -> Unit
    ): KNodeDisposable = DefaultReadlineModule.emitKeypressEvents(stream, onKeypress)
}
