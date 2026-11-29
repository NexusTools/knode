package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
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

internal class JsDelegatingDnsModule : KNodeDnsModule {
    private fun delegate(): KNodeDnsModule {
        val loaded = KNodeModuleRegistry.getOrLoad(KNodeModuleId.DNS)
        if (loaded === KNodeDns || loaded === this) {
            throw KNodeModuleNotEnabledException(KNodeModuleId.DNS)
        }
        return loaded as KNodeDnsModule
    }

    override fun lookup(hostname: String, options: KNodeDnsLookupOptions): KNodePromise<List<KNodeDnsLookupAddress>> =
        delegate().lookup(hostname, options)
    override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
        delegate().lookupService(address, port)
    override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> =
        delegate().resolve(hostname, rrtype)
    override fun resolve4(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        delegate().resolve4(hostname, ttl)
    override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        delegate().resolve6(hostname, ttl)
    override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        delegate().resolveMx(hostname)
    override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        delegate().resolveTxt(hostname)
    override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        delegate().resolveSrv(hostname)
    override fun resolveCname(hostname: String): KNodePromise<List<String>> =
        delegate().resolveCname(hostname)
    override fun resolveNs(hostname: String): KNodePromise<List<String>> =
        delegate().resolveNs(hostname)
    override fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        delegate().resolvePtr(hostname)
    override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        delegate().resolveSoa(hostname)
    override fun reverse(ip: String): KNodePromise<List<String>> =
        delegate().reverse(ip)
    override fun getServers(): List<String> = delegate().getServers()
    override fun setServers(servers: List<String>) = delegate().setServers(servers)
}
