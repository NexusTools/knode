package com.nexustools.knode.model

/**
 * Parsed path components produced by `path.parse` and accepted by `path.format`.
 */
data class KNodeParsedPath(
    val root: String = "",
    val dir: String = "",
    val base: String = "",
    val ext: String = "",
    val name: String = ""
)
