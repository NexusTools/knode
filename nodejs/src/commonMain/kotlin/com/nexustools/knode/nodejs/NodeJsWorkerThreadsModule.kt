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

/**
 * 1:1 lazy wrapper over Node.js `node:worker_threads`.
 */
class NodeJsWorkerThreadsModule : KNodeWorkerThreadsModule {
    private var cached: NodeWorkerThreadsExternal? = null

    private inline fun raw(): NodeWorkerThreadsExternal =
        cached ?: loadNodeBuiltin<NodeWorkerThreadsExternal>("node:worker_threads").also { cached = it }

    override val isMainThread: Boolean
        get() = jsAsBoolean(raw().isMainThread) ?: true

    override val threadId: Int
        get() = jsAsInt(raw().threadId) ?: 0

    override val workerData: Any?
        get() = NodeJsHelpers.fromJsValue(raw().workerData)

    override val parentPort: KNodeMessagePort?
        get() = raw().parentPort?.let { NativeMessagePort(it) }

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker {
        val opts = newJsObjectAs<NodeWorkerOptionsExternal>().apply {
            options.workerData?.let { workerData = NodeJsHelpers.toJsValue(it) }
            options.env?.let { env = NodeJsHelpers.toJsStringMap(it) }
            if (options.argv.isNotEmpty()) argv = NodeJsHelpers.toJsStringArray(options.argv)
            options.name?.let { name = it }
        }
        val rawWorker = mapNodeError {
            castJsAny<NodeWorkerExternal>(jsConstruct2(raw().Worker, jsFromString(scriptOrEntry), opts))
        }
        return NativeWorker(rawWorker)
    }

    override fun createMessageChannel(): KNodeMessageChannel =
        NativeMessageChannel(castJsAny(jsConstruct0(raw().MessageChannel)))

    private class NativeWorker(private val raw: NodeWorkerExternal) : KNodeWorker {
        private var disposedFlag = false
        private var cachedStdin: KNodeWritable? = null
        private var stdinResolved = false
        private var cachedStdout: KNodeReadable? = null
        private var cachedStderr: KNodeReadable? = null

        override val threadId: Int
            get() = jsAsInt(raw.threadId) ?: 0

        override val stdin: KNodeWritable?
            get() {
                if (!stdinResolved) {
                    stdinResolved = true
                    cachedStdin = raw.stdin?.let { NodeJsWritableAdapter(it) }
                }
                return cachedStdin
            }

        override val stdout: KNodeReadable
            get() = cachedStdout ?: NodeJsReadableAdapter(raw.stdout).also { cachedStdout = it }

        override val stderr: KNodeReadable
            get() = cachedStderr ?: NodeJsReadableAdapter(raw.stderr).also { cachedStderr = it }

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun postMessage(value: Any?) {
            mapNodeError { raw.postMessage(NodeJsHelpers.toJsValue(value)) }
        }

        override fun terminate(): KNodePromise<Int> {
            disposedFlag = true
            return jsPromiseToKNode(raw.terminate()) { jsAsInt(it) ?: 0 }
        }

        override fun ref(): KNodeWorker {
            raw.ref()
            return this
        }

        override fun unref(): KNodeWorker {
            raw.unref()
            return this
        }

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "message", jsFn1 { msg -> listener(NodeJsHelpers.fromJsValue(msg)) })

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "error", jsFn1 { err -> listener(mapJsFailure(err)) })

        override fun onExit(listener: (exitCode: Int) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "exit", jsFn1 { code -> listener(jsAsInt(code) ?: 0) })

        override fun onOnline(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "online", jsFn0(listener))

        override fun dispose() {
            if (!disposedFlag) {
                terminate()
            }
        }
    }

    private class NativeMessageChannel(private val raw: NodeMessageChannelExternal) : KNodeMessageChannel {
        private var disposedFlag = false
        private var cachedPort1: KNodeMessagePort? = null
        private var cachedPort2: KNodeMessagePort? = null

        override val port1: KNodeMessagePort
            get() = cachedPort1 ?: NativeMessagePort(raw.port1).also { cachedPort1 = it }

        override val port2: KNodeMessagePort
            get() = cachedPort2 ?: NativeMessagePort(raw.port2).also { cachedPort2 = it }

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

    private class NativeMessagePort(private val raw: NodeMessagePortExternal) : KNodeMessagePort {
        private var disposedFlag = false

        override val isDisposed: Boolean
            get() = disposedFlag

        override fun postMessage(value: Any?) {
            mapNodeError { raw.postMessage(NodeJsHelpers.toJsValue(value)) }
        }

        override fun start() {
            raw.start()
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                raw.close()
            }
        }

        override fun ref(): KNodeMessagePort {
            raw.ref()
            return this
        }

        override fun unref(): KNodeMessagePort {
            raw.unref()
            return this
        }

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "message", jsFn1 { msg -> listener(NodeJsHelpers.fromJsValue(msg)) })

        override fun onClose(listener: () -> Unit): KNodeDisposable =
            NodeJsHelpers.emitterListenerDisposable(raw, "close", jsFn0(listener))

        override fun dispose() {
            close()
        }
    }
}
