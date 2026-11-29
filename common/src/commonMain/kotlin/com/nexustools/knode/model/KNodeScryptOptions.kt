package com.nexustools.knode.model

/**
 * Key derivation parameters for `crypto.scrypt` and `crypto.scryptSync`.
 */
data class KNodeScryptOptions(
    val cost: Int = 16384,
    val blockSize: Int = 8,
    val parallelization: Int = 1,
    val maxmem: Long = 32L * 1024L * 1024L
)
