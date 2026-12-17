package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Built-in `node:dns` module delegating to the registered JS/Wasm platform implementation.
 */
actual object KNodeDns : KNodeDnsModule {
    private inline fun target(): KNodeDnsModule {
        val resolved = KNodeModuleRegistry.getFastOrLoad(KNodeModuleId.DNS) as KNodeDnsModule
        if (resolved === this) throw KNodeUnsupportedCapabilityException("dns")
        return resolved
    }

    actual val promises: KNodeDnsPromises
        get() = KNodeDnsPromises

    actual fun createResolver(): Resolver = Resolver()

    override fun lookup(hostname: String, options: KNodeDnsLookupOptions): KNodePromise<List<KNodeDnsLookupAddress>> =
        target().lookup(hostname, options)

    override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
        target().lookupService(address, port)

    override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> =
        target().resolve(hostname, rrtype)

    override fun resolve4(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        target().resolve4(hostname, ttl)

    override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        target().resolve6(hostname, ttl)

    override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        target().resolveMx(hostname)

    override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        target().resolveTxt(hostname)

    override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        target().resolveSrv(hostname)

    override fun resolveCname(hostname: String): KNodePromise<List<String>> =
        target().resolveCname(hostname)

    override fun resolveNs(hostname: String): KNodePromise<List<String>> =
        target().resolveNs(hostname)

    override fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        target().resolvePtr(hostname)

    override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        target().resolveSoa(hostname)

    override fun reverse(ip: String): KNodePromise<List<String>> =
        target().reverse(ip)

    override fun getServers(): List<String> = target().getServers()

    override fun setServers(servers: List<String>) = target().setServers(servers)
}
