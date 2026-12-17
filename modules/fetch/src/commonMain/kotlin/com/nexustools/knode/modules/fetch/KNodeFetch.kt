package com.nexustools.knode.modules.fetch

import com.nexustools.knode.api.KNodeFetchModule

/**
 * Built-in `node:fetch` module implementing WHATWG `fetch` and `Headers` over `node:http`,
 * `node:https`, and `node:zlib` with redirect handling and stream cloning.
 */
expect object KNodeFetch : KNodeFetchModule {
    internal fun isNativeBackend(): Boolean
}
