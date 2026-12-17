package com.nexustools.knode.modules.http2

import com.nexustools.knode.api.KNodeHttp2ClientSession
import com.nexustools.knode.api.KNodeHttp2Module
import com.nexustools.knode.api.KNodeHttp2Server
import com.nexustools.knode.api.KNodeHttp2ServerStream
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeHttp2Constants
import com.nexustools.knode.model.KNodeHttp2ServerOptions
import com.nexustools.knode.model.KNodeHttp2SessionOptions
import com.nexustools.knode.model.KNodeHttp2Settings
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeHttp2Server(val tag: String) : KNodeHttp2Server {
    override val listening: Boolean = false
    override val isDisposed: Boolean = false
    override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?): KNodeHttp2Server = this
    override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?): KNodeHttp2Server = this
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun address(): KNodeSocketAddress? = null
    override fun onStream(listener: (KNodeHttp2ServerStream, Map<String, String>) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun dispose() {}
}

private class FakeHttp2ClientSession(val authority: String) : KNodeHttp2ClientSession {
    override val closed: Boolean = false
    override val destroyed: Boolean = false
    override val remoteSettings: KNodeHttp2Settings = KNodeHttp2Settings()
    override val localSettings: KNodeHttp2Settings = KNodeHttp2Settings()
    override val isDisposed: Boolean = false
    override fun request(headers: Map<String, String>, endStream: Boolean) = throw UnsupportedOperationException()
    override fun settings(settings: KNodeHttp2Settings) {}
    override fun ping(): KNodePromise<Long> = KNodePromise.resolve(1L)
    override fun goaway(code: Int, lastStreamId: Int) {}
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun destroy(error: Throwable?, code: Int) {}
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun onClose(listener: () -> Unit): KNodeDisposable =
        object : KNodeDisposable { override fun dispose() {} }
    override fun dispose() {}
}

private class FakeHttp2Module : KNodeHttp2Module {
    override val constants: KNodeHttp2Constants get() = KNodeHttp2Constants
    override fun connect(
        authority: String,
        options: KNodeHttp2SessionOptions,
        listener: ((KNodeHttp2ClientSession) -> Unit)?
    ): KNodeHttp2ClientSession = FakeHttp2ClientSession(authority)
    override fun createServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server = FakeHttp2Server("plain")
    override fun createSecureServer(
        options: KNodeHttp2ServerOptions,
        onRequestHandler: ((KNodeHttp2ServerStream, Map<String, String>) -> Unit)?
    ): KNodeHttp2Server = FakeHttp2Server("secure")
}

@JestSuite("Http2JsDelegation")
val http2JsDelegationSuite = jestSuite("Http2JsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("Http2JsDelegation") {
        it("rejectsUnregisteredAndSelfAndDelegatesToRegisteredRuntime") {
            expect(KNodeHttp2.isNativeBackend()).toBe(false)
            expect(KNodeHttp2.constants).toBe(KNodeHttp2Constants)
            expect { KNodeHttp2.createServer() }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerProvider(KNodeHttp2ModuleProvider)
            expect { KNodeHttp2.createSecureServer(KNodeHttp2ServerOptions()) }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerInstance(KNodeModuleId.HTTP2, FakeHttp2Module())
            val sess = KNodeHttp2.connect("http://example.test") as FakeHttp2ClientSession
            expect(sess.authority).toBe("http://example.test")
            expect((KNodeHttp2.createServer() as FakeHttp2Server).tag).toBe("plain")
            expect((KNodeHttp2.createSecureServer(KNodeHttp2ServerOptions()) as FakeHttp2Server).tag).toBe("secure")
        }
    }
}
