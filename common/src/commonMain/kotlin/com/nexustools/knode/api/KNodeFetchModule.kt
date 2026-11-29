package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:fetch` module contract for WHATWG HTTP requests.
 */
interface KNodeFetchModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.FETCH

    fun fetch(url: String, init: KNodeFetchRequestInit = KNodeFetchRequestInit()): KNodePromise<KNodeFetchResponse>
    fun createHeaders(init: Map<String, String> = emptyMap()): KNodeFetchHeaders
}
