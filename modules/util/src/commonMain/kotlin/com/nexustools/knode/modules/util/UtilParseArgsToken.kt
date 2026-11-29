package com.nexustools.knode.modules.util

/**
 * Parsed token metadata emitted when `tokens = true` in [UtilParseArgsConfig].
 */
data class UtilParseArgsToken(
    val kind: String,
    val index: Int,
    val name: String? = null,
    val rawName: String? = null,
    val value: Any? = null,
    val inlineValue: Boolean? = null
)
