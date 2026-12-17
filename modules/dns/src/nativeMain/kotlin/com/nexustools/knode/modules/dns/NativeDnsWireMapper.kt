package com.nexustools.knode.modules.dns

import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.system.dns.KNodeDnsAddressRecordData
import com.nexustools.knode.system.dns.KNodeDnsMxRecordData
import com.nexustools.knode.system.dns.KNodeDnsNameRecordData
import com.nexustools.knode.system.dns.KNodeDnsPacket
import com.nexustools.knode.system.dns.KNodeDnsRecordType
import com.nexustools.knode.system.dns.KNodeDnsResponseCode
import com.nexustools.knode.system.dns.KNodeDnsSoaRecordData
import com.nexustools.knode.system.dns.KNodeDnsSrvRecordData
import com.nexustools.knode.system.dns.KNodeDnsTxtRecordData
import com.nexustools.knode.system.dns.KNodeDnsWireCodec
import com.nexustools.knode.exception.KNodeSystemException

internal object NativeDnsWireMapper {
    fun nextQueryId(): Int = randomDnsQueryId()

    fun encodeQueryPacket(queryId: Int, hostname: String, rrtype: String): ByteArray {
        val type = KNodeDnsRecordType.valueOf(rrtype.trim().uppercase())
        return KNodeDnsWireCodec.encodeQuery(queryId, hostname, type, recursionDesired = true)
    }

    fun decodeResponse(
        bytes: ByteArray,
        length: Int,
        expectedQueryId: Int,
        hostname: String,
        rrtype: String
    ): Pair<Boolean, List<DnsWireAnswer>> {
        val pkt: KNodeDnsPacket = KNodeDnsWireCodec.decodePacket(bytes, 0, length)
        if (pkt.id != expectedQueryId) {
            throw KNodeSystemException(
                "EBADRESP",
                -3000,
                "query$rrtype",
                "query$rrtype DNS transaction ID mismatch (expected $expectedQueryId, got ${pkt.id})"
            )
        }
        val rcode = KNodeDnsResponseCode.fromCode(pkt.responseCode)
        if (rcode == KNodeDnsResponseCode.NXDOMAIN) {
            throw KNodeSystemException("ENOTFOUND", -3008, "query$rrtype", "query$rrtype ENOTFOUND $hostname")
        }
        if (rcode != KNodeDnsResponseCode.NOERROR) {
            throw KNodeSystemException("ESERVFAIL", -3001, "query$rrtype", "query$rrtype ${rcode.name} $hostname")
        }
        val answers = pkt.answers.map { rr ->
            when (val data = rr.data) {
                is KNodeDnsAddressRecordData -> DnsWireAnswer(
                    typeName = if (data.isIpv6) "AAAA" else "A",
                    ttl = rr.ttl.toInt(),
                    address = data.address
                )
                is KNodeDnsMxRecordData -> DnsWireAnswer(
                    typeName = "MX",
                    ttl = rr.ttl.toInt(),
                    mx = KNodeDnsMxRecord(exchange = data.exchange, priority = data.preference)
                )
                is KNodeDnsNameRecordData -> DnsWireAnswer(
                    typeName = rr.type.name,
                    ttl = rr.ttl.toInt(),
                    name = data.domainName
                )
                is KNodeDnsTxtRecordData -> DnsWireAnswer(
                    typeName = "TXT",
                    ttl = rr.ttl.toInt(),
                    txt = data.entries
                )
                is KNodeDnsSrvRecordData -> DnsWireAnswer(
                    typeName = "SRV",
                    ttl = rr.ttl.toInt(),
                    srv = KNodeDnsSrvRecord(
                        name = data.target,
                        port = data.port,
                        priority = data.priority,
                        weight = data.weight
                    )
                )
                is KNodeDnsSoaRecordData -> DnsWireAnswer(
                    typeName = "SOA",
                    ttl = rr.ttl.toInt(),
                    soa = KNodeDnsSoaRecord(
                        nsname = data.mname,
                        hostmaster = data.rname,
                        serial = data.serial,
                        refresh = data.refresh,
                        retry = data.retry,
                        expire = data.expire,
                        minttl = data.minimum.toInt()
                    )
                )
                else -> DnsWireAnswer(typeName = rr.type.name, ttl = rr.ttl.toInt())
            }
        }
        return pkt.truncated to answers
    }
}
