package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:querystring` module contract for URL query string parsing and serialization.
 */
interface KNodeQuerystringModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.QUERYSTRING

    fun parse(
        str: String,
        sep: String = "&",
        eq: String = "=",
        options: KNodeQuerystringOptions = KNodeQuerystringOptions()
    ): Map<String, List<String>>

    fun stringify(
        obj: Map<String, List<String>>,
        sep: String = "&",
        eq: String = "="
    ): String

    fun escape(str: String): String
    fun unescape(str: String): String
}
