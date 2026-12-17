package com.nexustools.knode.modules.https

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeHttpsRequestOptions
import com.nexustools.knode.model.KNodeHttpsServerOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeHttpsServer(val tag: String) : KNodeHttpServer {
    override val listening: Boolean = false
    override val headersTimeoutMs: Long = 0L
    override val requestTimeoutMs: Long = 0L
    override val keepAliveTimeoutMs: Long = 0L
    override val isDisposed: Boolean = false
    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttpServer = this
    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttpServer = this
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun address(): KNodeSocketAddress? = null
    override fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun dispose() {}
}

private class FakeHttpsClientRequest(val url: String) : KNodeHttpClientRequest {
    override val method: String = "GET"
    override val path: String = "/"
    override val finished: Boolean = false
    override val headersSent: Boolean = false
    override val isWritable: Boolean = true
    override val isFinished: Boolean = false
    override val bytesWritten: Long = 0L
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false
    override fun setHeader(name: String, value: String) {}
    override fun getHeader(name: String): String? = null
    override fun removeHeader(name: String) {}
    override fun abort() {}
    override fun setTimeout(timeoutMs: Long, callback: (() -> Unit)?): KNodeHttpClientRequest = this
    override fun onResponse(listener: (KNodeHttpIncomingMessage) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onTimeout(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun write(buffer: KNodeBuffer): Boolean = true
    override fun write(text: String, encoding: KNodeBufferEncoding): Boolean = true
    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun onDrain(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onFinish(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

private class FakeHttpsModule : KNodeHttpsModule {
    override fun createServer(
        options: KNodeHttpsServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = FakeHttpsServer("https-srv")

    override fun request(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = FakeHttpsClientRequest("req:$url")

    override fun get(
        url: String,
        options: KNodeHttpsRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = FakeHttpsClientRequest("get:$url")
}

@JestSuite("HttpsJsDelegation")
val httpsJsDelegationSuite = jestSuite("HttpsJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("HttpsJsDelegation") {
        it("rejectsUnregisteredAndSelfAndDelegatesToRegisteredRuntime") {
            expect(KNodeHttps.isNativeBackend()).toBe(false)
            expect { KNodeHttps.createServer() }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerProvider(KNodeHttpsModuleProvider)
            expect { KNodeHttps.request("https://example.test") }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerInstance(KNodeModuleId.HTTPS, FakeHttpsModule())
            expect((KNodeHttps.createServer() as FakeHttpsServer).tag).toBe("https-srv")
            expect((KNodeHttps.request("https://a.test") as FakeHttpsClientRequest).url).toBe("req:https://a.test")
            expect((KNodeHttps.get("https://b.test") as FakeHttpsClientRequest).url).toBe("get:https://b.test")
        }
    }
}
