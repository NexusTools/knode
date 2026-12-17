package com.nexustools.knode.modules.url

import com.nexustools.knode.api.KNodeUrlModule

/**
 * Native/JVM `node:url` implementation backed by [DefaultUrlModule].
 */
actual object KNodeUrl : KNodeUrlModule by DefaultUrlModule {
    actual fun format(url: LegacyUrlObject): String = DefaultUrlModule.format(url)

    actual fun parse(
        urlString: String,
        parseQueryString: Boolean,
        slashesDenoteHost: Boolean
    ): LegacyUrlObject = DefaultUrlModule.parse(urlString, parseQueryString, slashesDenoteHost)

    actual fun resolve(from: String, to: String): String = DefaultUrlModule.resolve(from, to)

    actual fun fileURLToPath(url: String, options: FileUrlPathOptions): String =
        DefaultUrlModule.fileURLToPath(url, options)

    actual fun fileURLToPath(url: URL, options: FileUrlPathOptions): String =
        DefaultUrlModule.fileURLToPath(url, options)

    actual fun pathToFileURL(path: String, options: FileUrlPathOptions): URL =
        DefaultUrlModule.pathToFileURL(path, options)
}
