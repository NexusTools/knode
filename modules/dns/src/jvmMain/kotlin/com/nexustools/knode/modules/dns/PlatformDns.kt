package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo
import java.io.File

internal actual object PlatformDns {
    actual fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> =
        JvmCommonDnsSupport.lookup(hostname, options)

    actual fun lookupService(address: String, port: Int): KNodeDnsServiceInfo =
        JvmCommonDnsSupport.lookupService(address, port)

    actual fun defaultServers(): List<String> {
        val resolv = File("/etc/resolv.conf")
        if (resolv.canRead()) {
            val parsed = DnsServerParser.parseResolvConfText(resolv.readText())
            if (parsed.isNotEmpty()) return parsed
        }
        return emptyList()
    }

    actual fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> = JvmCommonDnsSupport.queryWire(serverHost, serverPort, hostname, rrtype, timeoutMs)
}
