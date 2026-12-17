package com.nexustools.knode.modules.http

import com.nexustools.knode.api.KNodeHttpClientRequest
import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.api.KNodeNetServer
import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeHttpRequestOptions
import com.nexustools.knode.model.KNodeHttpServerOptions
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.modules.net.KNodeNet
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeHttpServer(val tag: String) : KNodeHttpServer {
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

private class FakeHttpClientRequest(val url: String) : KNodeHttpClientRequest {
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

private class FakeHttpModule : KNodeHttpModule {
    override val methods: List<String> = listOf("FAKE")
    override val statusCodes: Map<Int, String> = mapOf(299 to "Fake")
    override fun createServer(
        options: KNodeHttpServerOptions,
        requestListener: ((KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit)?
    ): KNodeHttpServer = FakeHttpServer("srv")
    override fun request(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = FakeHttpClientRequest("req:$url")
    override fun get(
        url: String,
        options: KNodeHttpRequestOptions,
        callback: ((KNodeHttpIncomingMessage) -> Unit)?
    ): KNodeHttpClientRequest = FakeHttpClientRequest("get:$url")
}

@JestSuite("HttpJsDelegation")
val httpJsDelegationSuite = jestSuite("HttpJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("HttpJsDelegation") {
        it("rejectsUnregisteredAndSelfAndDelegatesToRegisteredRuntime") {
            expect(KNodeHttp.isNativeBackend()).toBe(false)
            expect { KNodeHttp.methods }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerProvider(KNodeHttpModuleProvider)
            expect { KNodeHttp.statusCodes }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerInstance(KNodeModuleId.HTTP, FakeHttpModule())
            expect(KNodeHttp.methods).toEqual(listOf("FAKE"))
            expect(KNodeHttp.statusCodes).toEqual(mapOf(299 to "Fake"))
            expect((KNodeHttp.createServer() as FakeHttpServer).tag).toBe("srv")
            expect((KNodeHttp.request("http://a.test") as FakeHttpClientRequest).url).toBe("req:http://a.test")
            expect((KNodeHttp.get("http://b.test") as FakeHttpClientRequest).url).toBe("get:http://b.test")

            val unusedServer: KNodeNetServer = KNodeNet.let {
                object : KNodeNetServer {
                    override val listening: Boolean = false
                    override val maxConnections: Int = 0
                    override val isDisposed: Boolean = false
                    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeNetServer = this
                    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeNetServer = this
                    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                    override fun address(): KNodeSocketAddress? = null
                    override fun getConnections(): KNodePromise<Int> = KNodePromise.resolve(0)
                    override fun onConnection(listener: (KNodeNetSocket) -> Unit): KNodeDisposable =
                        object : KNodeDisposable { override fun dispose() {} }
                    override fun onListening(listener: () -> Unit): KNodeDisposable =
                        object : KNodeDisposable { override fun dispose() {} }
                    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
                        object : KNodeDisposable { override fun dispose() {} }
                    override fun onClose(listener: () -> Unit): KNodeDisposable =
                        object : KNodeDisposable { override fun dispose() {} }
                    override fun dispose() {}
                }
            }
            expect((KNodeHttp.createTransportServer(unusedServer) as FakeHttpServer).tag).toBe("srv")
            expect(
                (KNodeHttp.sendTransportRequest("http://c.test", socketOpener = { _, _ ->
                    throw UnsupportedOperationException()
                }) as FakeHttpClientRequest).url
            ).toBe("req:http://c.test")
        }
    }
}
