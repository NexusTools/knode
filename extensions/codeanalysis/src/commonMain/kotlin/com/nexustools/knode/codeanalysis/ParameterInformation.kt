package com.nexustools.knode.codeanalysis

/**
 * Parameter metadata surfaced inside [SignatureInformation].
 */
data class ParameterInformation(
    val label: String,
    val documentation: String? = null
)
