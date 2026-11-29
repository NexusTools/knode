package com.nexustools.knode.modules.url

/**
 * Platform path-style override options for `url.fileURLToPath` and `url.pathToFileURL`.
 */
data class FileUrlPathOptions(
    val windows: Boolean? = null
)
