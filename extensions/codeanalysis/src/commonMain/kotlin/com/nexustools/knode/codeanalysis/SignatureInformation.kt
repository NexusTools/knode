package com.nexustools.knode.codeanalysis

/**
 * Single callable signature entry displayed during signature help.
 */
data class SignatureInformation(
    val label: String,
    val documentation: String? = null,
    val parameters: List<ParameterInformation> = emptyList(),
    val activeParameter: Int = 0
)
