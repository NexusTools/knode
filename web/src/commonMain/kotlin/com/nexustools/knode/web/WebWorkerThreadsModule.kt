@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeMessageChannel
import com.nexustools.knode.api.KNodeMessagePort
import com.nexustools.knode.api.KNodeWorker
import com.nexustools.knode.api.KNodeWorkerThreadsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeWorkerOptions
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

/**
 * 1:1 Web `Worker` and `MessageChannel` implementation for `node:worker_threads`.
 */
class WebWorkerThreadsModule : KNodeWorkerThreadsModule {
    private var nextThreadId = 1

    override val isMainThread: Boolean
        get() = WebPlatformBridge.isMainBrowserThread()

    override val threadId: Int
        get() = if (isMainThread) 0 else 1

    override val workerData: Any? = null

    override val parentPort: KNodeMessagePort? by lazy {
        if (isMainThread) null else BrowserMessagePort(WebPlatformBridge.globalThisObject())
    }

    override fun createWorker(scriptOrEntry: String, options: KNodeWorkerOptions): KNodeWorker {
        val raw = WebPlatformBridge.createWebWorker(scriptOrEntry, options.name)
        val worker = BrowserWebWorker(nextThreadId++, raw)
        options.workerData?.let { worker.postMessage(it) }
        return worker
    }

    override fun createMessageChannel(): KNodeMessageChannel {
        val raw = WebPlatformBridge.createMessageChannel()
        return BrowserMessageChannel(raw)
    }

    private class BrowserWebWorker(
        override val threadId: Int,
        private val raw: JsAny
    ) : KNodeWorker {
        private var disposedFlag = false
        private val messageListeners = mutableListOf<(Any?) -> Unit>()
        private val errorListeners = mutableListOf<(Throwable) -> Unit>()
        private val exitListeners = mutableListOf<(Int) -> Unit>()
        private val onlineListeners = mutableListOf<() -> Unit>()

        override val stdin: KNodeWritable? = null
        override val stdout: KNodeReadable = WebMemoryReadable(KNodeBuffer.EMPTY)
        override val stderr: KNodeReadable = WebMemoryReadable(KNodeBuffer.EMPTY)
        override val isDisposed: Boolean get() = disposedFlag

        init {
            WebPlatformBridge.call2(
                raw,
                "addEventListener",
                WebPlatformBridge.fromString("message"),
                WebPlatformBridge.fn1 { evt ->
                    val data = evt?.let { WebPlatformBridge.getProp(it, "data") }
                    val unwrapped = unwrapData(data)
                    for (l in messageListeners.toList()) l(unwrapped)
                }
            )
            WebPlatformBridge.call2(
                raw,
                "addEventListener",
                WebPlatformBridge.fromString("error"),
                WebPlatformBridge.fn1 { evt ->
                    val err = WebPlatformBridge.mapWebFailure(evt, "Web Worker error", "worker")
                    for (l in errorListeners.toList()) l(err)
                }
            )
        }

        override fun postMessage(value: Any?) {
            WebPlatformBridge.call1(raw, "postMessage", WebHelpers.toJsValue(value))
        }

        override fun terminate(): KNodePromise<Int> {
            if (!disposedFlag) {
                disposedFlag = true
                WebPlatformBridge.call0(raw, "terminate")
                for (l in exitListeners.toList()) l(0)
            }
            return KNodePromise.resolve(0)
        }

        override fun ref(): KNodeWorker = this
        override fun unref(): KNodeWorker = this

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable {
            messageListeners.add(listener)
            return disp(messageListeners, listener)
        }

        override fun onError(listener: (Throwable) -> Unit): KNodeDisposable {
            errorListeners.add(listener)
            return disp(errorListeners, listener)
        }

        override fun onExit(listener: (exitCode: Int) -> Unit): KNodeDisposable {
            exitListeners.add(listener)
            return disp(exitListeners, listener)
        }

        override fun onOnline(listener: () -> Unit): KNodeDisposable {
            onlineListeners.add(listener)
            listener()
            return disp(onlineListeners, listener)
        }

        override fun dispose() {
            terminate()
        }

        private fun <T> disp(list: MutableList<T>, item: T): KNodeDisposable = object : KNodeDisposable {
            override var isDisposed: Boolean = false
            override fun dispose() {
                if (!isDisposed) {
                    isDisposed = true
                    list.remove(item)
                }
            }
        }
    }

    private class BrowserMessageChannel(raw: JsAny) : KNodeMessageChannel {
        private var disposedFlag = false
        override val port1: KNodeMessagePort = BrowserMessagePort(WebPlatformBridge.getProp(raw, "port1")!!)
        override val port2: KNodeMessagePort = BrowserMessagePort(WebPlatformBridge.getProp(raw, "port2")!!)
        override val isDisposed: Boolean get() = disposedFlag

        override fun dispose() {
            if (!disposedFlag) {
                disposedFlag = true
                port1.close()
                port2.close()
            }
        }
    }

    private class BrowserMessagePort(private val raw: JsAny) : KNodeMessagePort {
        private var disposedFlag = false
        private val messageListeners = mutableListOf<(Any?) -> Unit>()
        private val closeListeners = mutableListOf<() -> Unit>()
        private var listenerRegistered = false

        override val isDisposed: Boolean get() = disposedFlag

        override fun postMessage(value: Any?) {
            WebPlatformBridge.call1(raw, "postMessage", WebHelpers.toJsValue(value))
        }

        override fun start() {
            if (WebPlatformBridge.typeOf(WebPlatformBridge.getProp(raw, "start")) == "function") {
                WebPlatformBridge.call0(raw, "start")
            }
        }

        override fun close() {
            if (!disposedFlag) {
                disposedFlag = true
                if (WebPlatformBridge.typeOf(WebPlatformBridge.getProp(raw, "close")) == "function") {
                    WebPlatformBridge.call0(raw, "close")
                }
                for (l in closeListeners.toList()) l()
            }
        }

        override fun ref(): KNodeMessagePort = this
        override fun unref(): KNodeMessagePort = this

        override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable {
            if (!listenerRegistered) {
                listenerRegistered = true
                WebPlatformBridge.call2(
                    raw,
                    "addEventListener",
                    WebPlatformBridge.fromString("message"),
                    WebPlatformBridge.fn1 { evt ->
                        val data = evt?.let { WebPlatformBridge.getProp(it, "data") }
                        val unwrapped = unwrapData(data)
                        for (l in messageListeners.toList()) l(unwrapped)
                    }
                )
                start()
            }
            messageListeners.add(listener)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        messageListeners.remove(listener)
                    }
                }
            }
        }

        override fun onClose(listener: () -> Unit): KNodeDisposable {
            closeListeners.add(listener)
            return object : KNodeDisposable {
                override var isDisposed: Boolean = false
                override fun dispose() {
                    if (!isDisposed) {
                        isDisposed = true
                        closeListeners.remove(listener)
                    }
                }
            }
        }

        override fun dispose() {
            close()
        }
    }

    private companion object {
        fun unwrapData(raw: JsAny?): Any? {
            if (raw == null || WebPlatformBridge.isNullOrUndefined(raw)) return null
            return when (WebPlatformBridge.typeOf(raw)) {
                "string" -> WebPlatformBridge.asString(raw)
                "boolean" -> WebPlatformBridge.asBoolean(raw)
                "number" -> WebPlatformBridge.asDouble(raw)
                else -> if (WebPlatformBridge.isUint8Array(raw)) WebPlatformBridge.fromUint8Array(raw) else WebOpaqueHandle(raw)
            }
        }
    }
}
