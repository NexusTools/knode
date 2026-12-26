package com.nexustools.knode.codeanalysis

/**
 * Signature help payload highlighting the active callable signature and parameter index.
 */
data class SignatureHelpInfo(
    val signatures: List<SignatureInformation>,
    val activeSignature: Int = 0,
    val activeParameter: Int = 0
)
