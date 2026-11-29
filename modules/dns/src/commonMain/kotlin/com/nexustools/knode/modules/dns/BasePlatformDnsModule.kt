package com.nexustools.knode.modules.dns

import com.nexustools.knode.api.KNodeDnsModule
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock

internal data class DnsWireAnswer(
    val typeName: String,
    val ttl: Int,
    val address: String? = null,
    val name: String? = null,
    val mx: KNodeDnsMxRecord? = null,
    val txt: List<String>? = null,
    val srv: KNodeDnsSrvRecord? = null,
    val soa: KNodeDnsSoaRecord? = null
)

internal interface DnsPlatformBackend {
    fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress>
    fun lookupService(address: String, port: Int): KNodeDnsServiceInfo
    fun defaultServers(): List<String>
    fun queryWire(serverHost: String, serverPort: Int, hostname: String, rrtype: String, timeoutMs: Int = 5000): List<DnsWireAnswer>
    fun <T> submitAsync(work: () -> T): KNodePromise<T>
}

internal class BasePlatformDnsModule(
    private val backend: DnsPlatformBackend
) : KNodeDnsModule {
    private val serversLock = KNodePlatformLock()
    private var configuredServers: List<String>? = null

    override fun lookup(
        hostname: String,
        options: KNodeDnsLookupOptions
    ): KNodePromise<List<KNodeDnsLookupAddress>> = backend.submitAsync {
        backend.lookup(hostname, options)
    }

    override fun lookupService(address: String, port: Int): KNodePromise<KNodeDnsServiceInfo> =
        backend.submitAsync {
            backend.lookupService(address, port)
        }

    override fun resolve(hostname: String, rrtype: String): KNodePromise<List<Any>> =
        backend.submitAsync {
            when (val upper = rrtype.trim().uppercase()) {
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
        backend.submitAsync {
            queryWithCnameFollow(hostname, "A").mapNotNull { ans ->
                ans.address?.let { addr ->
                    KNodeDnsRecordWithTtl(address = addr, ttl = if (ttl) ans.ttl else null)
                }
            }
        }

    override fun resolve6(hostname: String, ttl: Boolean): KNodePromise<List<KNodeDnsRecordWithTtl>> =
        backend.submitAsync {
            queryWithCnameFollow(hostname, "AAAA").mapNotNull { ans ->
                ans.address?.let { addr ->
                    KNodeDnsRecordWithTtl(address = addr, ttl = if (ttl) ans.ttl else null)
                }
            }
        }

    override fun resolveMx(hostname: String): KNodePromise<List<KNodeDnsMxRecord>> =
        backend.submitAsync {
            queryWithCnameFollow(hostname, "MX").mapNotNull { it.mx }
        }

    override fun resolveTxt(hostname: String): KNodePromise<List<List<String>>> =
        backend.submitAsync {
            queryWithCnameFollow(hostname, "TXT").mapNotNull { it.txt }
        }

    override fun resolveSrv(hostname: String): KNodePromise<List<KNodeDnsSrvRecord>> =
        backend.submitAsync {
            queryWithCnameFollow(hostname, "SRV").mapNotNull { it.srv }
        }

    override fun resolveCname(hostname: String): KNodePromise<List<String>> =
        backend.submitAsync {
            queryAnswers(hostname, "CNAME").mapNotNull { it.name }
        }

    override fun resolveNs(hostname: String): KNodePromise<List<String>> =
        backend.submitAsync {
            queryAnswers(hostname, "NS").mapNotNull { it.name }
        }

    override fun resolvePtr(hostname: String): KNodePromise<List<String>> =
        backend.submitAsync {
            queryAnswers(hostname, "PTR").mapNotNull { it.name }
        }

    override fun resolveSoa(hostname: String): KNodePromise<KNodeDnsSoaRecord> =
        backend.submitAsync {
            resolveSoaSync(hostname)
        }

    override fun reverse(ip: String): KNodePromise<List<String>> =
        backend.submitAsync {
            val arpa = DnsServerParser.toReverseArpaName(ip)
            queryAnswers(arpa, "PTR").mapNotNull { it.name }
        }

    override fun getServers(): List<String> = serversLock.withLock {
        configuredServers?.toList() ?: backend.defaultServers()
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
        val servers = getServers().ifEmpty { listOf("8.8.8.8", "1.1.1.1") }
        var lastError: Throwable? = null
        for (srv in servers) {
            val ep = DnsServerParser.parseServer(srv)
            try {
                return backend.queryWire(ep.host, ep.port, hostname, rrtype)
            } catch (err: Throwable) {
                lastError = err
            }
        }
        throw lastError ?: KNodeException("No DNS servers available for query $hostname $rrtype", code = "ESERVFAIL")
    }
}
