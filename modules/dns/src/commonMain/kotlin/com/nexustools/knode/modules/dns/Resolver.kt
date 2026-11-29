package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Independent DNS [Resolver] instance with isolated server configuration matching Node.js `dns.Resolver`.
 */
open class Resolver(
    initialServers: List<String> = KNodeDns.getServers()
) {
    private val lock = KNodePlatformLock()
    private var servers: List<String> = initialServers.toList()
    private var cancelled = false

    fun getServers(): List<String> = lock.withLock { servers.toList() }

    fun setServers(servers: List<String>) {
        for (s in servers) {
            DnsServerParser.parseServer(s)
        }
        lock.withLock {
            this.servers = servers.toList()
        }
    }

    fun cancel() {
        lock.withLock {
            cancelled = true
        }
    }

    fun resolve(hostname: String, rrtype: String = "A"): KNodePromise<List<Any>> =
        withScopedServers { KNodeDns.resolve(hostname, rrtype) }

    fun resolve4(hostname: String, ttl: Boolean = false): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        withScopedServers { KNodeDns.resolve4(hostname, ttl) }

    fun resolve6(hostname: String, ttl: Boolean = false): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        withScopedServers { KNodeDns.resolve6(hostname, ttl) }

    fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        withScopedServers { KNodeDns.resolveMx(hostname) }

    fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        withScopedServers { KNodeDns.resolveTxt(hostname) }

    fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        withScopedServers { KNodeDns.resolveSrv(hostname) }

    fun resolveCname(hostname: String): KNodePromise<List<String>> =
        withScopedServers { KNodeDns.resolveCname(hostname) }

    fun resolveNs(hostname: String): KNodePromise<List<String>> =
        withScopedServers { KNodeDns.resolveNs(hostname) }

    fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        withScopedServers { KNodeDns.resolvePtr(hostname) }

    fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        withScopedServers { KNodeDns.resolveSoa(hostname) }

    fun reverse(ip: String): KNodePromise<List<String>> =
        withScopedServers { KNodeDns.reverse(ip) }

    private fun <T> withScopedServers(block: () -> KNodePromise<T>): KNodePromise<T> {
        val prev = KNodeDns.getServers()
        val scoped = getServers()
        return if (scoped != prev && scoped.isNotEmpty()) {
            KNodeDns.setServers(scoped)
            try {
                block()
            } finally {
                KNodeDns.setServers(prev)
            }
        } else {
            block()
        }
    }
}
