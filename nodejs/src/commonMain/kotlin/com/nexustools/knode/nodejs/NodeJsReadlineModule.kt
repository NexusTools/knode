@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeReadlineInterface
import com.nexustools.knode.api.KNodeReadlineModule
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeReadlineOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:readline`.
 */
class NodeJsReadlineModule : KNodeReadlineModule {
    private var cached: NodeReadlineExternal? = null

    private inline fun raw(): NodeReadlineExternal =
        cached ?: loadNodeBuiltin<NodeReadlineExternal>("node:readline").also { cached = it }

    override fun createInterface(options: KNodeReadlineOptions): KNodeReadlineInterface {
        val opts = newJsObjectAs<NodeReadlineOptionsExternal>().apply {
            input = unwrapOrBridgeReadable(options.input)
            options.output?.let { output = unwrapOrBridgeWritable(it) }
            options.terminal?.let { terminal = it }
            prompt = options.prompt
            historySize = options.historySize
            removeHistoryDuplicates = options.removeHistoryDuplicates
            crlfDelay = options.crlfDelayMs.toDouble()
        }
        val (jsSig, sigDisp) = NodeJsHelpers.attachAbortSignal(options.signal) {}
        if (jsSig != null) opts.signal = jsSig
        return NativeReadlineInterface(mapNodeError { raw().createInterface(opts) }, sigDisp)
    }

    override fun clearLine(stream: KNodeWritable, dir: Int): Boolean =
        raw().clearLine(unwrapOrBridgeWritable(stream), dir)

    override fun clearScreenDown(stream: KNodeWritable): Boolean =
        raw().clearScreenDown(unwrapOrBridgeWritable(stream))

    override fun cursorTo(stream: KNodeWritable, x: Int, y: Int?): Boolean {
        val s = unwrapOrBridgeWritable(stream)
        return if (y != null) raw().cursorTo(s, x, y) else raw().cursorTo(s, x)
    }

    override fun moveCursor(stream: KNodeWritable, dx: Int, dy: Int): Boolean =
        raw().moveCursor(unwrapOrBridgeWritable(stream), dx, dy)

    private fun unwrapOrBridgeReadable(readable: KNodeReadable): JsAny {
        if (readable is NodeJsNativeStreamOwner) return readable.rawStream
        val streamMod = loadNodeBuiltin<NodeStreamModuleExternal>("node:stream")
        val opts = newJsObjectAs<NodeStreamOptionsExternal>().apply { read = jsFn0 {} }
        val pass = castJsAny<NodeBridgeReadableExternal>(jsConstruct1(streamMod.Readable, opts))
        readable.onData { buf -> pass.push(kBufferToJsView(buf)) }
        readable.onEnd { pass.push(null) }
        return pass
    }

    private fun unwrapOrBridgeWritable(writable: KNodeWritable): JsAny {
        if (writable is NodeJsNativeStreamOwner) return writable.rawStream
        val streamMod = loadNodeBuiltin<NodeStreamModuleExternal>("node:stream")
        val opts = newJsObjectAs<NodeStreamOptionsExternal>().apply {
            write = jsFn3 { chunk, _, cb ->
                try {
                    writable.write(NodeJsHelpers.toKNodeBufferAny(chunk))
                    cb?.let { jsCallFn0(it) }
                } catch (t: Throwable) {
                    cb?.let { jsCallFn1(it, toJsError(t)) }
                }
            }
        }
        return jsConstruct1(streamMod.Writable, opts)
    }

    private class NativeReadlineInterface(
        private val raw: NodeReadlineInterfaceExternal,
        private val sigDisp: KNodeDisposable?
    ) : KNodeReadlineInterface {
        private var disposedFlag = false

        override val line: String
            get() = raw.line ?: ""

        override val cursor: Int
            get() = jsAsInt(raw.cursor) ?: 0

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun question(query: String, signal: KNodeAbortSignal?): KNodePromise<String> {
            val resolvers = KNodePromise.withResolvers<String>(NodeJsHelpers.activeEventLoop())
            val opts = newJsObjectAs<NodeSignalOptionExternal>()
            val (jsSig, disp) = NodeJsHelpers.attachAbortSignal(signal) {}
            if (jsSig != null) opts.signal = jsSig
            val cb = jsFn1 { answer ->
                disp?.dispose()
                resolvers.resolve(jsAsString(answer) ?: "")
            }
            raw.question(query, opts, cb)
            return resolvers.promise
        }

        override fun prompt(preserveCursor: Boolean) {
            raw.prompt(preserveCursor)
        }

        override fun setPrompt(prompt: String) {
            raw.setPrompt(prompt)
        }

        override fun getPrompt(): String = raw.getPrompt()

        override fun pause(): KNodeReadlineInterface {
            raw.pause()
            return this
        }

        override fun resume(): KNodeReadlineInterface {
            raw.resume()
            return this
        }

        override fun write(data: String) {
            raw.write(data)
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                sigDisp?.dispose()
                raw.close()
            }
        }

        override fun onLine(listener: (String) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "line",
                jsFn1 { line -> listener(jsAsString(line) ?: "") }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", jsFn0(listener))

        override fun onPause(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "pause", jsFn0(listener))

        override fun onResume(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "resume", jsFn0(listener))

        override fun onSigInt(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "SIGINT", jsFn0(listener))

        override fun dispose() {
            close()
        }
    }
}

private external interface NodeBridgeReadableExternal : JsAny {
    fun push(chunk: JsAny?): Boolean
}
