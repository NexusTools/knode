package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise

/**
 * Promise-based `node:dns/promises` facade delegating directly to [KNodeDns].
 */
object KNodeDnsPromises {
    fun lookup(hostname: String, options: KNodeDnsLookupOptions = KNodeDnsLookupOptions()): KNodePromise<List<KNodeDnsLookupAddress>> =
        KNodeDns.lookup(hostname, options)

    fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
        KNodeDns.lookupService(address, port)

    fun resolve(hostname: String, rrtype: String = "A"): KNodePromise<List<Any>> =
        KNodeDns.resolve(hostname, rrtype)

    fun resolve4(hostname: String, ttl: Boolean = false): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        KNodeDns.resolve4(hostname, ttl)

    fun resolve6(hostname: String, ttl: Boolean = false): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        KNodeDns.resolve6(hostname, ttl)

    fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        KNodeDns.resolveMx(hostname)

    fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        KNodeDns.resolveTxt(hostname)

    fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        KNodeDns.resolveSrv(hostname)

    fun resolveCname(hostname: String): KNodePromise<List<String>> =
        KNodeDns.resolveCname(hostname)

    fun resolveNs(hostname: String): KNodePromise<List<String>> =
        KNodeDns.resolveNs(hostname)

    fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        KNodeDns.resolvePtr(hostname)

    fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        KNodeDns.resolveSoa(hostname)

    fun reverse(ip: String): KNodePromise<List<String>> =
        KNodeDns.reverse(ip)

    fun getServers(): List<String> = KNodeDns.getServers()

    fun setServers(servers: List<String>) = KNodeDns.setServers(servers)
}
