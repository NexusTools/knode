package com.nexustools.knode.model

/**
 * Options for `querystring.parse`.
 */
data class KNodeQuerystringOptions(
    val maxKeys: Int = 1000,
    val decodeURIComponent: ((String) -> String)? = null
)
