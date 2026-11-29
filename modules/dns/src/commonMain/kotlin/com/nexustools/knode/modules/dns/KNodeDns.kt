package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise

/**
 * Built-in `node:dns` module implementation with OS `getaddrinfo`/`getnameinfo` lookup,
 * RFC 1035 wire queries over UDP/TCP, `dns.promises`, and [Resolver].
 */
object KNodeDns : KNodeDnsModule by createPlatformDnsModule() {
    val promises: KNodeDnsPromises
        get() = KNodeDnsPromises

    fun createResolver(): Resolver = Resolver()
}
