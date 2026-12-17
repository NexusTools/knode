package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

private class FakeFetchResponse(
    override val url: String,
    override val headers: KNodeFetchHeaders
) : KNodeFetchResponse {
    override val status: Int = 200
    override val statusText: String = "OK"
    override val ok: Boolean = true
    override val redirected: Boolean = false
    override val body: KNodeReadable? = null
    override val bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.EMPTY)
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.EMPTY)
    override fun text(): KNodePromise<String> = KNodePromise.resolve("ok")
    override fun clone(): KNodeFetchResponse = this
}

private class FakeFetchModule : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        KNodePromise.resolve(FakeFetchResponse(url, createHeaders(init.headers)))

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders =
        FetchHeaders(init + ("x-fake" to "1"))
}

@JestSuite("FetchJsDelegation")
val fetchJsDelegationSuite = jestSuite("FetchJsDelegation") {
    afterEach { KNodeModuleRegistry.clear() }

    describe("FetchJsDelegation") {
        it("rejectsUnregisteredAndSelfAndDelegatesToRegisteredRuntime") {
            expect(KNodeFetch.isNativeBackend()).toBe(false)
            expect { KNodeFetch.createHeaders() }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerProvider(KNodeFetchModuleProvider)
            expect { KNodeFetch.fetch("https://example.test") }.toThrow(KNodeModuleNotEnabledException::class)

            KNodeModuleRegistry.registerInstance(KNodeModuleId.FETCH, FakeFetchModule())
            val hdrs = KNodeFetch.createHeaders(mapOf("a" to "b"))
            expect(hdrs.get("x-fake")).toBe("1")

            var resolvedUrl: String? = null
            val loop = KNodeEventLoop()
            loop.withCurrent {
                KNodeFetch.fetch("https://delegated.test").then { resp ->
                    resolvedUrl = resp.url
                }
            }
            loop.run()
            expect(resolvedUrl).toBe("https://delegated.test")
        }
    }
}
