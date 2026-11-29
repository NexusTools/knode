@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 lazy wrapper over Node.js `node:worker_threads`.
 */
class NodeJsWorkerThreadsModule : KNodeWorkerThreadsModule {
    private val rawModule: JsAny by lazy {
        NodeJsModuleBridge.requireBuiltin("node:worker_threads")
    }

    override val isMainThread: Boolean
        get() = NodeJsModuleBridge.asBoolean(NodeJsModuleBridge.getProp(rawModule, "isMainThread")) ?: true

    override val threadId: Int
        get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(rawModule, "threadId")) ?: 0

    override val workerData: Any?
        get() = unwrapValue(NodeJsModuleBridge.getProp(rawModule, "workerData"))

    override val parentPort: KNodeMessagePort?
        get() = NodeJsModuleBridge.getProp(rawModule, "parentPort")?.let { NativeMessagePort(it) }

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker {
        val opts = NodeJsModuleBridge.newObject()
        options.workerData?.let { NodeJsModuleBridge.setProp(opts, "workerData", wrapValue(it)) }
        options.env?.let { NodeJsModuleBridge.setProp(opts, "env", NodeJsHelpers.toJsStringMap(it)) }
        if (options.argv.isNotEmpty()) {
            NodeJsModuleBridge.setProp(opts, "argv", NodeJsHelpers.toJsStringArray(options.argv))
        }
        options.name?.let { NodeJsModuleBridge.setProp(opts, "name", NodeJsModuleBridge.fromString(it)) }
        val rawWorker = NodeJsModuleBridge.construct2(rawModule, "Worker", NodeJsModuleBridge.fromString(scriptOrEntry), opts)
        return NativeWorker(rawWorker)
    }

    override fun createMessageChannel(): KNodeMessageChannel {
        val raw = NodeJsModuleBridge.construct0(rawModule, "MessageChannel")
        return NativeMessageChannel(raw)
    }

    private fun wrapValue(v: Any?): JsAny? = NodeJsHelpers.toJsValue(v)

    private fun unwrapValue(raw: JsAny?): Any? = NodeJsHelpers.fromJsValue(raw)

    private inner class NativeWorker(private val raw: JsAny) : KNodeWorker {
        private var disposedFlag = false

        override val threadId: Int
            get() = NodeJsModuleBridge.asInt(NodeJsModuleBridge.getProp(raw, "threadId")) ?: 0

        override val stdin: KNodeWritable? by lazy {
            NodeJsModuleBridge.getProp(raw, "stdin")?.let { NodeJsWritableAdapter(it) }
        }

        override val stdout: KNodeReadable by lazy {
            NodeJsReadableAdapter(NodeJsModuleBridge.getProp(raw, "stdout")!!)
        }

        override val stderr: KNodeReadable by lazy {
            NodeJsReadableAdapter(NodeJsModuleBridge.getProp(raw, "stderr")!!)
        }

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun postMessage(value: Any?) {
            NodeJsModuleBridge.call1(raw, "postMessage", wrapValue(value))
        }

        override fun terminate(): KNodePromise<Int> {
            disposedFlag = true
            val p = NodeJsModuleBridge.call0(raw, "terminate")!!
            return NodeJsModuleBridge.promiseToKNode(p) { NodeJsModuleBridge.asInt(it) ?: 0 }
        }

        override fun ref(): KNodeWorker {
            NodeJsModuleBridge.call0(raw, "ref")
            return this
        }

        override fun unref(): KNodeWorker {
            NodeJsModuleBridge.call0(raw, "unref")
            return this
        }

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "message",
                NodeJsModuleBridge.fn1 { msg -> listener(unwrapValue(msg)) }
            )

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "error",
                NodeJsModuleBridge.fn1 { err -> listener(NodeJsModuleBridge.mapJsFailure(err)) }
            )

        override fun onExit(listener: (exitCode: Int) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "exit",
                NodeJsModuleBridge.fn1 { code -> listener(NodeJsModuleBridge.asInt(code) ?: 0) }
            )

        override fun onOnline(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "online", NodeJsModuleBridge.fn0(listener))

        override fun dispose() {
            if (!disposedFlag) {
                terminate()
            }
        }
    }

    private inner class NativeMessageChannel(private val raw: JsAny) : KNodeMessageChannel {
        private var disposedFlag = false

        override val port1: KNodeMessagePort by lazy {
            NativeMessagePort(NodeJsModuleBridge.getProp(raw, "port1")!!)
        }

        override val port2: KNodeMessagePort by lazy {
            NativeMessagePort(NodeJsModuleBridge.getProp(raw, "port2")!!)
        }

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                port1.close()
                port2.close()
            }
        }
    }

    private inner class NativeMessagePort(private val raw: JsAny) : KNodeMessagePort {
        private var disposedFlag = false

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun postMessage(value: Any?) {
            NodeJsModuleBridge.call1(raw, "postMessage", wrapValue(value))
        }

        override fun start() {
            NodeJsModuleBridge.call0(raw, "start")
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                NodeJsModuleBridge.call0(raw, "close")
            }
        }

        override fun ref(): KNodeMessagePort {
            NodeJsModuleBridge.call0(raw, "ref")
            return this
        }

        override fun unref(): KNodeMessagePort {
            NodeJsModuleBridge.call0(raw, "unref")
            return this
        }

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(
                raw,
                "message",
                NodeJsModuleBridge.fn1 { msg -> listener(unwrapValue(msg)) }
            )

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", NodeJsModuleBridge.fn0(listener))

        override fun dispose() {
            close()
        }
    }
}
