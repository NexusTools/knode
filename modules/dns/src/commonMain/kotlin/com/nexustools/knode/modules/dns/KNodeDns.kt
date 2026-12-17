package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule

/**
 * Built-in `node:dns` module implementation with OS `getaddrinfo`/`getnameinfo` lookup,
 * RFC 1035 wire queries over UDP/TCP, `dns.promises`, and [Resolver].
 */
expect object KNodeDns : KNodeDnsModule {
    val promises: KNodeDnsPromises
    fun createResolver(): Resolver
}
