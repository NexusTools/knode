package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

internal class JsDelegatingFetchModule : KNodeFetchModule {
    private fun target(): KNodeFetchModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.FETCH)
        if (loaded === KNodeFetch) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.FETCH)
        }
        return loaded as KNodeFetchModule
    }

    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        target().fetch(url, init)

    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders =
        target().createHeaders(init)
}
