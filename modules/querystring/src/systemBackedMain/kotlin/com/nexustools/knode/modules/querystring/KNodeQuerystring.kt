package com.nexustools.knode.modules.querystring

import com.nexustools.knode.api.KNodeQuerystringModule

/**
 * Native/JVM `node:querystring` implementation backed by [DefaultQuerystringModule].
 */
actual object KNodeQuerystring : KNodeQuerystringModule by DefaultQuerystringModule {
    actual fun stringify(
        obj: Map<String, List<String>>,
        sep: String,
        eq: String,
        encodeURIComponent: (String) -> String
    ): String = DefaultQuerystringModule.stringify(obj, sep, eq, encodeURIComponent)
}
