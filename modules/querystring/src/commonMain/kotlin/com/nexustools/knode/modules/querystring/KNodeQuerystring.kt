package com.nexustools.knode.modules.querystring

import com.nexustools.knode.api.KNodeQuerystringModule

/**
 * Node.js-compatible `node:querystring` implementation supporting `parse`, `stringify`,
 * `escape`, and `unescape`.
 */
expect object KNodeQuerystring : KNodeQuerystringModule {
    fun stringify(
        obj: Map<String, List<String>>,
        sep: String = "&",
        eq: String = "=",
        encodeURIComponent: (String) -> String
    ): String
}
