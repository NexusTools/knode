package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:fetch` entry point delegating to the registered Node.js or Web implementation.
 */
actual object KNodeFetch : KNodeFetchModule {
    internal actual fun isNativeBackend(): Boolean = false

    private fun target(): KNodeFetchModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.FETCH)
        if (resolved === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.FETCH)
        }
        return resolved as KNodeFetchModule
    }

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        target().fetch(url, init)

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders =
        target().createHeaders(init)
}
