package com.nexustools.knode.modules.util

/**
 * Configuration for [KNodeUtil.parseArgs].
 */
data class UtilParseArgsConfig(
    val args: List<String> = emptyList(),
    val options: Map<String, UtilParseArgsOption> = emptyMap(),
    val strict: Boolean = true,
    val allowPositionals: Boolean = !strict,
    val allowNegative: Boolean = false,
    val tokens: Boolean = false
)
