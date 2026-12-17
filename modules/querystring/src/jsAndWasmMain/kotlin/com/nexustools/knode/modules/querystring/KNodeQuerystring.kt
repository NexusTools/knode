package com.nexustools.knode.modules.querystring

import com.nexustools.knode.api.KNodeQuerystringModule
import com.nexustools.knode.model.KNodeQuerystringOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:querystring` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultQuerystringModule].
 */
actual object KNodeQuerystring : KNodeQuerystringModule {
    private fun target(): KNodeQuerystringModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.QUERYSTRING)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.QUERYSTRING)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeQuerystringModule
        } else {
            DefaultQuerystringModule
        }
    }

    override fun parse(
        str: String,
        sep: String,
        eq: String,
        options: KNodeQuerystringOptions
    ): Map<String, List<String>> = target().parse(str, sep, eq, options)

    override fun stringify(
        obj: Map<String, List<String>>,
        sep: String,
        eq: String
    ): String = target().stringify(obj, sep, eq)

    actual fun stringify(
        obj: Map<String, List<String>>,
        sep: String,
        eq: String,
        encodeURIComponent: (String) -> String
    ): String = DefaultQuerystringModule.stringify(obj, sep, eq, encodeURIComponent)

    override fun escape(str: String): String = target().escape(str)
    override fun unescape(str: String): String = target().unescape(str)
}
