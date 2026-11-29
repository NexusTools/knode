@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:readline`.
 */
class NodeJsReadlineModule : KNodeReadlineModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:readline")
    }

    override fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface {
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "input", unwrapOrBridgeReadable(options.input))
        options.output?.let { NodeJsModuleBridge.setProp(opts, "output", unwrapOrBridgeWritable(it)) }
        options.terminal?.let { NodeJsModuleBridge.setProp(opts, "terminal", NodeJsModuleBridge.fromBoolean(it)) }
        NodeJsModuleBridge.setProp(opts, "prompt", NodeJsModuleBridge.fromString(options.prompt))
        NodeJsModuleBridge.setProp(opts, "historySize", NodeJsModuleBridge.fromInt(options.historySize))
        NodeJsModuleBridge.setProp(opts, "removeHistoryDuplicates", NodeJsModuleBridge.fromBoolean(options.removeHistoryDuplicates))
        NodeJsModuleBridge.setProp(opts, "crlfDelay", NodeJsModuleBridge.fromDouble(options.crlfDelayMs.toDouble()))
        val (jsSig, sigDisp) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
        val raw = NodeJsModuleBridge.call1(rawModule, "createInterface", opts)!!
        return NativeReadlineInterface(raw, sigDisp)
    }

    override fun clearLine(stream: KNodeWritable, dir: Int): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call2(rawModule, "clearLine", unwrapOrBridgeWritable(stream), NodeJsModuleBridge.fromInt(dir))
        ) ?: false

    override fun clearScreenDown(stream: KNodeWritable): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call1(rawModule, "clearScreenDown", unwrapOrBridgeWritable(stream))
        ) ?: false

    override fun cursorTo(stream: KNodeWritable, x: Int, y: Int?): Boolean {
        val s = unwrapOrBridgeWritable(stream)
        val res = if (y != null) {
            NodeJsModuleBridge.call3(rawModule, "cursorTo", s, NodeJsModuleBridge.fromInt(x), NodeJsModuleBridge.fromInt(y))
        } else {
            NodeJsModuleBridge.call2(rawModule, "cursorTo", s, NodeJsModuleBridge.fromInt(x))
        }
        return NodeJsModuleBridge.asBoolean(res) ?: false
    }

    override fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean =
        NodeJsModuleBridge.asBoolean(
            NodeJsModuleBridge.call3(
                rawModule,
                "moveCursor",
                unwrapOrBridgeWritable(stream),
                NodeJsModuleBridge.fromInt(dx),
                NodeJsModuleBridge.fromInt(dy)
            )
        ) ?: false

    private fun unwrapOrBridgeReadable(readable: KNodeReadable): JsAny {
        if (readable is NodeJsNativeStreamOwner) return readable.rawStream
        val streamMod = NodeJsModuleBridge.requireBuiltin("node:stream")
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(opts, "read", NodeJsModuleBridge.fn0 {})
        val pass = NodeJsModuleBridge.construct1(streamMod, "Readable", opts)
        readable.onData { buf -> NodeJsModuleBridge.call1(pass, "push", NodeJsModuleBridge.toUint8Array(buf)) }
        readable.onEnd { NodeJsModuleBridge.call1(pass, "push", null) }
        return pass
    }

    private fun unwrapOrBridgeWritable(writable: KNodeWritable): JsAny {
        if (writable is NodeJsNativeStreamOwner) return writable.rawStream
        val streamMod = NodeJsModuleBridge.requireBuiltin("node:stream")
        val opts = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(
            opts,
            "write",
            NodeJsModuleBridge.fn3 { chunk, _, cb ->
                try {
                    writable.write(NodeJsHelpers.toKNodeBufferAny(chunk))
                    invokeCb(cb, null)
                } catch (t: Throwable) {
                    invokeCb(cb, NodeJsModuleBridge.toJsError(t))
                }
            }
        )
        return NodeJsModuleBridge.construct1(streamMod, "Writable", opts)
    }

    private fun invokeCb(cb: JsAny?, arg: JsAny?) {
        if (cb == null) return
        val w = NodeJsModuleBridge.newObject()
        NodeJsModuleBridge.setProp(w, "fn", cb)
        if (arg == null) NodeJsModuleBridge.call0(w, "fn") else NodeJsModuleBridge.call1(w, "fn", arg)
    }

    private class NativeReadlineInterface(
        private val raw: JsAny,
        private val sigDisp: KNodeDisposable?
    ) : KNodeReadlineInterface {
        private var disposedFlag = false

        override val line: String
            get() = NodeJsModuleBridge.asString(NodeJsModuleBridge.getProp(raw, "line")) ?: ""

        override val cursor: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "cursor")) ?: 0

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun question(query: String, signal: KNodeAbortSignal?): KNodePromise<String> {
            val resolvers = KNodePromise.withResolvers<String>(NodeJsHelpers.activeEventLoop())
            val opts = NodeJsModuleBridge.newObject()
            val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
            if (jsSig != null) NodeJsModuleBridge.setProp(opts, "signal", jsSig)
            val cb = NodeJsModuleBridge.fn1 { answer ->
                disp?.dispose()
                resolvers.resolve(NodeJsModuleBridge.asString(answer) ?: "")
            }
            NodeJsModuleBridge.call3(raw, "question", NodeJsModuleBridge.fromString(query), opts, cb)
            return resolvers.promise
        }

        override fun prompt(preserveCursor: Boolean) {
            NodeJsModuleBridge.call1(raw, "prompt", NodeJsModuleBridge.fromBoolean(preserveCursor))
        }

        override fun setPrompt(prompt: String) {
            NodeJsModuleBridge.call1(raw, "setPrompt", NodeJsModuleBridge.fromString(prompt))
        }

        override fun getPrompt(): String =
            NodeJsModuleBridge.asString(NodeJsModuleBridge.call0(raw, "getPrompt")) ?: ""

        override fun pause(): KNodeReadlineInterface {
            NodeJsModuleBridge.call0(raw, "pause")
            return this
        }

        override fun resume(): KNodeReadlineInterface {
            NodeJsModuleBridge.call0(raw, "resume")
            return this
        }

        override fun write(data: String) {
            NodeJsModuleBridge.call1(raw, "write", NodeJsModuleBridge.fromString(data))
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                sigDisp?.dispose()
                NodeJsModuleBridge.call0(raw, "close")
            }
        }

        override fun onLine(listener: (String) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "line",
                NodeJsModuleBridge.fn1 { line -> listener(NodeJsModuleBridge.asString(line) ?: "") }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", NodeJsModuleBridge.fn0(listener))

        override fun onPause(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "pause", NodeJsModuleBridge.fn0(listener))

        override fun onResume(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "resume", NodeJsModuleBridge.fn0(listener))

        override fun onSigInt(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "SIGINT", NodeJsModuleBridge.fn0(listener))

        override fun dispose() {
            close()
        }
    }
}
