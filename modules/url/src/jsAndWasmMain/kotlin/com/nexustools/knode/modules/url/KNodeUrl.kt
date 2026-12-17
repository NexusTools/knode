package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.api.KNodeUrlObject
import com.nexustools.knode.api.KNodeUrlSearchParams
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:url` entry point delegating to the registered Node.js or Web
 * implementation when installed, falling back to [DefaultUrlModule].
 */
actual object KNodeUrl : KNodeUrlModule {
    private fun target(): KNodeUrlModule {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.URL)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.URL)
        return if (loaded != null && loaded !== this) {
            loaded as KNodeUrlModule
        } else {
            DefaultUrlModule
        }
    }

    override fun parseUrl(input: String, base: String?): KNodeUrlObject =
        target().parseUrl(input, base)

    override fun createSearchParams(init: String): KNodeUrlSearchParams =
        target().createSearchParams(init)

    override fun format(url: KNodeUrlObject): String =
        target().format(url)

    actual fun format(url: LegacyUrlObject): String =
        DefaultUrlModule.format(url)

    actual fun parse(
        urlString: String,
        parseQueryString: Boolean,
        slashesDenoteHost: Boolean
    ): LegacyUrlObject = DefaultUrlModule.parse(urlString, parseQueryString, slashesDenoteHost)

    actual fun resolve(from: String, to: String): String =
        DefaultUrlModule.resolve(from, to)

    override fun fileURLToPath(url: String): String =
        target().fileURLToPath(url)

    actual fun fileURLToPath(url: String, options: FileUrlPathOptions): String =
        DefaultUrlModule.fileURLToPath(url, options)

    actual fun fileURLToPath(url: URL, options: FileUrlPathOptions): String =
        DefaultUrlModule.fileURLToPath(url, options)

    override fun pathToFileURL(path: String): KNodeUrlObject =
        target().pathToFileURL(path)

    actual fun pathToFileURL(path: String, options: FileUrlPathOptions): URL =
        DefaultUrlModule.pathToFileURL(path, options)

    override fun domainToASCII(domain: String): String =
        target().domainToASCII(domain)

    override fun domainToUnicode(domain: String): String =
        target().domainToUnicode(domain)
}
