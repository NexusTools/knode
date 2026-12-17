package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo

internal expect object PlatformDns {
    fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress>
    fun lookupService(address: String, port: Int): KNodeDnsServiceInfo
    fun defaultServers(): List<String>
    fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int = 5000
    ): List<DnsWireAnswer>
}
