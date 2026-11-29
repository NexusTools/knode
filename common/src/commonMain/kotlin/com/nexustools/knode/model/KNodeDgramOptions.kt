package com.nexustools.knode.model

import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Configuration options for `dgram.createSocket`.
 */
data class KNodeDgramOptions(
    val type: KNodeDgramSocketType = KNodeDgramSocketType.UDP4,
    val reuseAddr: Boolean = false,
    val ipv6Only: Boolean = false,
    val recvBufferSize: Int? = null,
    val sendBufferSize: Int? = null,
    val signal: KNodeAbortSignal? = null
)
