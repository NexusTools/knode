package com.nexustools.knode.model

/**
 * Asymmetric key generation parameters for `crypto.generateKeyPair`.
 */
data class KNodeKeyPairOptions(
    val modulusLength: Int = 2048,
    val publicExponent: Int = 65537,
    val namedCurve: String? = null
)
