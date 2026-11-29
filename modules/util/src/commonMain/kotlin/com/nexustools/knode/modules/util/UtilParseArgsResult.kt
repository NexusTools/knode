package com.nexustools.knode.modules.util

/**
 * Output of [KNodeUtil.parseArgs] containing option values, positional args, and optional tokens.
 */
data class UtilParseArgsResult(
    val values: Map<String, Any?>,
    val positionals: List<String>,
    val tokens: List<UtilParseArgsToken>? = null
)
