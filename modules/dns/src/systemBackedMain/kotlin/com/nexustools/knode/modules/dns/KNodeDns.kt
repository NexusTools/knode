package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher

/**
 * Built-in `node:dns` module implementation with OS `getaddrinfo`/`getnameinfo` lookup,
 * RFC 1035 wire queries over UDP/TCP, `dns.promises`, and [Resolver].
 */
actual object KNodeDns : KNodeDnsModule {
    private val serversLock = KNodePlatformLock()
    private var configuredServers: List<String>? = null

    actual val promises: KNodeDnsPromises
        get() = KNodeDnsPromises

    actual fun createResolver(): Resolver = Resolver()

    private fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    override fun lookup(
        hostname: String,
        options: KNodeDnsLookupOptions
    ): KNodePromise<List<KNodeDnsLookupAddress>> = submitAsync {
        PlatformDns.lookup(hostname, options)
    }

    override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
        submitAsync {
            PlatformDns.lookupService(address, port)
        }

    override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> =
        submitAsync {
            when (rrtype.trim().uppercase()) {
                "A" -> queryAnswers(hostname, "A").mapNotNull { it.address }
                "AAAA" -> queryAnswers(hostname, "AAAA").mapNotNull { it.address }
                "MX" -> queryAnswers(hostname, "MX").mapNotNull { it.mx }
                "TXT" -> queryAnswers(hostname, "TXT").mapNotNull { it.txt }
                "SRV" -> queryAnswers(hostname, "SRV").mapNotNull { it.srv }
                "CNAME" -> queryAnswers(hostname, "CNAME").mapNotNull { it.name }
                "NS" -> queryAnswers(hostname, "NS").mapNotNull { it.name }
                "PTR" -> queryAnswers(hostname, "PTR").mapNotNull { it.name }
                "SOA" -> listOf(resolveSoaSync(hostname))
                else -> throw KNodeException("Unsupported DNS record type '$rrtype'", code = "EINVAL")
            }
        }

    override fun resolve4(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        submitAsync {
            queryWithCnameFollow(hostname, "A").mapNotNull { ans ->
                ans.address?.let { addr ->
                    KNodeDnsRecordWithTtl(address = addr, ttl = if (ttl) ans.ttl else null)
                }
            }
        }

    override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        submitAsync {
            queryWithCnameFollow(hostname, "AAAA").mapNotNull { ans ->
                ans.address?.let { addr ->
                    KNodeDnsRecordWithTtl(address = addr, ttl = if (ttl) ans.ttl else null)
                }
            }
        }

    override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        submitAsync {
            queryWithCnameFollow(hostname, "MX").mapNotNull { it.mx }
        }

    override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        submitAsync {
            queryWithCnameFollow(hostname, "TXT").mapNotNull { it.txt }
        }

    override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        submitAsync {
            queryWithCnameFollow(hostname, "SRV").mapNotNull { it.srv }
        }

    override fun resolveCname(hostname: String): KNodePromise<List<String>> =
        submitAsync {
            queryAnswers(hostname, "CNAME").mapNotNull { it.name }
        }

    override fun resolveNs(hostname: String): KNodePromise<List<String>> =
        submitAsync {
            queryAnswers(hostname, "NS").mapNotNull { it.name }
        }

    override fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        submitAsync {
            queryAnswers(hostname, "PTR").mapNotNull { it.name }
        }

    override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        submitAsync {
            resolveSoaSync(hostname)
        }

    override fun reverse(ip: String): KNodePromise<List<String>> =
        submitAsync {
            val arpa = DnsServerParser.toReverseArpaName(ip)
            queryAnswers(arpa, "PTR").mapNotNull { it.name }
        }

    override fun getServers(): List<String> = serversLock.withLock {
        configuredServers?.toList() ?: PlatformDns.defaultServers()
    }

    override fun setServers(servers: List<String>) {
        for (srv in servers) {
            DnsServerParser.parseServer(srv)
        }
        serversLock.withLock {
            configuredServers = servers.toList()
        }
    }

    private fun resolveSoaSync(hostname: String): KNodeDnsSoaRecord =
        queryWithCnameFollow(hostname, "SOA").firstNotNullOfOrNull { it.soa }
            ?: throw KNodeException("querySoa ENODATA $hostname", code = "ENODATA")

    private fun queryWithCnameFollow(hostname: String, rrtype: String, depth: Int = 0): List<DnsWireAnswer> {
        val answers = queryAnswers(hostname, rrtype)
        val matching = answers.filter { it.typeName.equals(rrtype, ignoreCase = true) }
        if (matching.isNotEmpty() || depth >= 8) return matching
        val cnameTarget = answers.firstOrNull { it.typeName == "CNAME" }?.name ?: return emptyList()
        return queryWithCnameFollow(cnameTarget, rrtype, depth + 1)
    }

    private fun queryAnswers(hostname: String, rrtype: String): List<DnsWireAnswer> {
        val servers = getServers()
        if (servers.isEmpty()) {
            throw KNodeException("No DNS servers available for query $hostname $rrtype", code = "ESERVFAIL")
        }
        var lastError: Throwable? = null
        for (srv in servers) {
            val ep = DnsServerParser.parseServer(srv)
            try {
                return PlatformDns.queryWire(ep.host, ep.port, hostname, rrtype)
            } catch (err: Throwable) {
                lastError = err
            }
        }
        throw lastError ?: KNodeException("No DNS servers available for query $hostname $rrtype", code = "ESERVFAIL")
    }
}
