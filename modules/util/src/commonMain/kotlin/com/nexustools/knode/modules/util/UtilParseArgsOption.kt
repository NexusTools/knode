package com.nexustools.knode.modules.util

/**
 * Individual CLI option schema entry for [KNodeUtil.parseArgs].
 */
data class UtilParseArgsOption(
    val type: String,
    val multiple: Boolean = false,
    val short: String? = null,
    val default: Any? = null
)
