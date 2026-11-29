package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise

/**
 * Built-in `node:fetch` module implementing WHATWG `fetch` and `Headers` over `node:http`,
 * `node:https`, and `node:zlib` with redirect handling and stream cloning.
 */
object KNodeFetch : KNodeFetchModule {
    private val delegate: KNodeFetchModule by lazy { createPlatformFetchModule() }

    internal fun isNativeBackend(): Boolean = delegate is BasePlatformFetchModule

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        delegate.fetch(url, init)

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders =
        delegate.createHeaders(init)
}
