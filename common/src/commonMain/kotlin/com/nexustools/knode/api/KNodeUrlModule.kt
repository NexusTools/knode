package com.nexustools.knode.api

import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:url` module contract for WHATWG URL parsing, search params, and file URL conversion.
 */
interface KNodeUrlModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.URL

    fun parseUrl(input: String, base: String? = null): KNodeUrlObject
    fun createSearchParams(init: String = ""): KNodeUrlSearchParams
    fun format(url: KNodeUrlObject): String
    fun fileURLToPath(url: String): String
    fun pathToFileURL(path: String): KNodeUrlObject
    fun domainToASCII(domain: String): String
    fun domainToUnicode(domain: String): String
}
