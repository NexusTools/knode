package com.nexustools.knode.model

/**
 * PEM-encoded public/private key pair returned by `crypto.generateKeyPair`.
 */
data class KNodeCryptoKeyPair(
    val publicKeyPem: String,
    val privateKeyPem: String
)
