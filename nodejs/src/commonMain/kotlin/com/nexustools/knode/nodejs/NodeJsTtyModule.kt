@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeTtyModule
import com.nexustools.knode.api.KNodeTtyReadStream
import com.nexustools.knode.api.KNodeTtyWriteStream
import com.nexustools.knode.io.KNodeDisposable
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:tty`.
 */
class NodeJsTtyModule : KNodeTtyModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:tty")
    }

    override fun isatty(fd: Int): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "isatty", NodeJsModuleBridge.fromInt(fd))
        ) ?: false

    override fun createReadStream(fd: Int): KNodeTtyReadStream =
        NativeTtyReadStream(NodeJsModuleBridge.construct1(rawModule, "ReadStream", NodeJsModuleBridge.fromInt(fd)))

    override fun createWriteStream(fd: Int): KNodeTtyWriteStream =
        NativeTtyWriteStream(NodeJsModuleBridge.construct1(rawModule, "WriteStream", NodeJsModuleBridge.fromInt(fd)))

    private class NativeTtyReadStream(raw: JsAny) : NodeJsReadableAdapter(raw), KNodeTtyReadStream {
        override val isTTY: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "isTTY")) ?: false

        override val isRaw: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "isRaw")) ?: false

        override fun setRawMode(mode: Boolean): KNodeTtyReadStream {
            NodeJsModuleBridge.call1(rawStream, "setRawMode", NodeJsModuleBridge.fromBoolean(mode))
            return this
        }
    }

    private class NativeTtyWriteStream(raw: JsAny) : NodeJsWritableAdapter(raw), KNodeTtyWriteStream {
        override val isTTY: Boolean
            get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawStream, "isTTY")) ?: false

        override val columns: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "columns")) ?: 80

        override val rows: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawStream, "rows")) ?: 24

        override fun clearLine(dir: Int): Boolean =
            NodeJsModuleBridge.asBoolean(
                NodeJsModuleBridge.call1(rawStream, "clearLine", NodeJsModuleBridge.fromInt(dir))
            ) ?: false

        override fun clearScreenDown(): Boolean =
            NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.call0(rawStream, "clearScreenDown")) ?: false

        override fun cursorTo(x: Int, y: Int?): Boolean {
            val res = if (y != null) {
                NodeJsModuleBridge.call2(rawStream, "cursorTo", NodeJsModuleBridge.fromInt(x), NodeJsModuleBridge.fromInt(y))
            } else {
                NodeJsModuleBridge.call1(rawStream, "cursorTo", NodeJsModuleBridge.fromInt(x))
            }
            return NodeJsModuleBridge.asBoolean(res) ?: false
        }

        override fun moveCursor(dx: Int, dy: Int): Boolean =
            NodeJsModuleBridge.asBoolean(
                NodeJsModuleBridge.call2(rawStream, "moveCursor", NodeJsModuleBridge.fromInt(dx), NodeJsModuleBridge.fromInt(dy))
            ) ?: false

        override fun getColorDepth(): Int =
            NodeJsModuleBridge.asInt(NodeJsModuleBridge.call0(rawStream, "getColorDepth")) ?: 1

        override fun hasColors(count: Int): Boolean =
            NodeJsModuleBridge.asBoolean(
                NodeJsModuleBridge.call1(rawStream, "hasColors", NodeJsModuleBridge.fromInt(count))
            ) ?: false

        override fun onResize(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(rawStream, "resize", NodeJsModuleBridge.fn0(listener))
    }
}
