package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.promise.KNodePromise
import java.io.File

internal class JvmDnsBackend : DnsPlatformBackend {
    override fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> =
        JvmCommonDnsSupport.lookup(hostname, options)

    override fun lookupService(address: String, port: Int): KNodeDnsServiceInfo =
        JvmCommonDnsSupport.lookupService(address, port)

    override fun defaultServers(): List<String> {
        val resolv = File("/etc/resolv.conf")
        if (resolv.canRead()) {
            val parsed = DnsServerParser.parseResolvConfText(resolv.readText())
            if (parsed.isNotEmpty()) return parsed
        }
        return listOf("8.8.8.8", "1.1.1.1")
    }

    override fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> = JvmCommonDnsSupport.queryWire(serverHost, serverPort, hostname, rrtype, timeoutMs)

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        JvmCommonDnsSupport.submitAsync(work)
}
