package com.nexustools.knode.api

import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodeBuiltinModule
import com.nexustools.knode.runtime.KNodeModuleId

/**
 * Built-in `node:dns` module contract for host lookup and DNS resource record queries.
 */
interface KNodeDnsModule : KNodeBuiltinModule {
    override val moduleId: KNodeModuleId
        get() = KNodeModuleId.DNS

    fun lookup(hostname: String, options: KNodeDnsLookupOptions = KNodeDnsLookupOptions()): KNodePromise<List<KNodeDnsLookupAddress>>
    fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo>
    fun resolve(hostname: String, rrtype: String = "A"): KNodePromise<List<Any>>
    fun resolve4(hostname: String, ttl: Boolean = false): KNodePromise<List<KNodeDnsRecordWithTtl>>
    fun resolve6(hostname: String, ttl: Boolean = false): KNodePromise<List<KNodeDnsRecordWithTtl>>
    fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>>
    fun resolveTxt(hostname: String): KNodePromise<List<List<String>>>
    fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>>
    fun resolveCname(hostname: String): KNodePromise<List<String>>
    fun resolveNs(hostname: String): KNodePromise<List<String>>
    fun resolvePtr(hostname: String): KNodePromise<List<String>>
    fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord>
    fun reverse(ip: String): KNodePromise<List<String>>
    fun getServers(): List<String>
    fun setServers(servers: List<String>)
}
