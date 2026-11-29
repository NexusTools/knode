package com.nexustools.knode.model

/**
 * Sender address metadata delivered with incoming UDP datagrams.
 */
data class KNodeDgramRemoteInfo(
    val address: String,
    val family: String,
    val port: Int,
    val size: Int
)
