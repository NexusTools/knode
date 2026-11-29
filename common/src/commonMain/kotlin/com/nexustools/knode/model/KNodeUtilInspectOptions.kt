package com.nexustools.knode.model

/**
 * Formatting options for `util.inspect`.
 */
data class KNodeUtilInspectOptions(
    val showHidden: Boolean = false,
    val depth: Int? = 2,
    val colors: Boolean = false,
    val compact: Boolean = true,
    val sorted: Boolean = false,
    val maxArrayLength: Int = 100,
    val maxStringLength: Int = 10000
)
