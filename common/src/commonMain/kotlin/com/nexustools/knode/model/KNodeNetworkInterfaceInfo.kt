package com.nexustools.knode.model

/**
 * Network interface address descriptor returned by `os.networkInterfaces`.
 */
data class KNodeNetworkInterfaceInfo(
    val address: String,
    val netmask: String,
    val family: String,
    val mac: String,
    val internal: Boolean,
    val cidr: String? = null,
    val scopeid: Int? = null
)
