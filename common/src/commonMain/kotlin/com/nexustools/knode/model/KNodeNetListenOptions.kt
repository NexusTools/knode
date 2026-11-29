package com.nexustools.knode.model

import com.nexustools.knode.events.KNodeAbortSignal

/**
 * Listen options for `net.Server.listen` and `http.Server.listen`.
 */
data class KNodeNetListenOptions(
    val port: Int = 0,
    val host: String? = null,
    val path: String? = null,
    val backlog: Int = 511,
    val exclusive: Boolean = false,
    val ipv6Only: Boolean = false,
    val signal: KNodeAbortSignal? = null
)
