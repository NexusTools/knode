@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.io.KNodeDisposable
import kotlin.js.ExperimentalWasmJsInterop

/**
 * 1:1 lazy wrapper over Node.js `node:tty`.
 */
class NodeJsTtyModule : KNodeTtyModule {
    private var cached: NodeTtyExternal? = null

    private inline fun raw(): NodeTtyExternal =
        cached ?: loadNodeBuiltin<NodeTtyExternal>("node:tty").also { cached = it }

    override fun isatty(fd: Int): Boolean =
        raw().isatty(fd)

    override fun createReadStream(fd: Int): KNodeTtyReadStream =
        NativeTtyReadStream(mapNodeError { castJsAny(jsConstruct1(raw().ReadStream, jsFromInt(fd))) })

    override fun createWriteStream(fd: Int): KNodeTtyWriteStream =
        NativeTtyWriteStream(mapNodeError { castJsAny(jsConstruct1(raw().WriteStream, jsFromInt(fd))) })

    private class NativeTtyReadStream(
        override val rawStream: NodeTtyReadStreamExternal
    ) : NodeJsReadableAdapter(rawStream), KNodeTtyReadStream {
        override val isTTY: Boolean
            get() = rawStream.isTTY

        override val isRaw: Boolean
            get() = rawStream.isRaw

        override fun setRawMode(mode: Boolean): KNodeTtyReadStream {
            mapNodeError { rawStream.setRawMode(mode) }
            return this
        }
    }

    private class NativeTtyWriteStream(
        override val rawStream: NodeTtyWriteStreamExternal
    ) : NodeJsWritableAdapter(rawStream), KNodeTtyWriteStream {
        override val isTTY: Boolean
            get() = rawStream.isTTY

        override val columns: Int
            get() = jsAsInt(rawStream.columns) ?: 80

        override val rows: Int
            get() = jsAsInt(rawStream.rows) ?: 24

        override fun clearLine(dir: Int): Boolean = rawStream.clearLine(dir)

        override fun clearScreenDown(): Boolean = rawStream.clearScreenDown()

        override fun cursorTo(x: Int, y: Int?): Boolean =
            if (y != null) rawStream.cursorTo(x, y) else rawStream.cursorTo(x)

        override fun moveCursor(dx: Int, dy: Int): Boolean = rawStream.moveCursor(dx, dy)

        override fun getColorDepth(): Int = rawStream.getColorDepth()

        override fun hasColors(count: Int): Boolean = rawStream.hasColors(count)

        override fun onResize(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(rawStream, "resize", jsFn0(listener))
    }
}
