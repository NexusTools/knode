package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlModule

/**
 * Built-in `node:url` module implementation supporting WHATWG `URL`/`URLSearchParams`,
 * `fileURLToPath`/`pathToFileURL`, legacy `parse`/`format`/`resolve`, and IDNA `domainToASCII`/`domainToUnicode`.
 */
expect object KNodeUrl : KNodeUrlModule {
    fun format(url: LegacyUrlObject): String

    fun parse(
        urlString: String,
        parseQueryString: Boolean = false,
        slashesDenoteHost: Boolean = false
    ): LegacyUrlObject

    fun resolve(from: String, to: String): String

    fun fileURLToPath(url: String, options: FileUrlPathOptions): String
    fun fileURLToPath(url: URL, options: FileUrlPathOptions = FileUrlPathOptions()): String
    fun pathToFileURL(path: String, options: FileUrlPathOptions): URL
}
