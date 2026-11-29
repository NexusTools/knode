package com.nexustools.knode.model

/**
 * Bound or remote socket endpoint address returned by `net`, `tls`, and `dgram` sockets/servers.
 */
data class KNodeSocketAddress(
    val address: String,
    val family: String,
    val port: Int
)
