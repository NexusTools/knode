package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.system.dns.KNodeDnsAddressRecordData
import com.nexustools.knode.system.dns.KNodeDnsMxRecordData
import com.nexustools.knode.system.dns.KNodeDnsNameRecordData
import com.nexustools.knode.system.dns.KNodeDnsPacket
import com.nexustools.knode.system.dns.KNodeDnsRecord
import com.nexustools.knode.system.dns.KNodeDnsRecordType
import com.nexustools.knode.system.dns.KNodeDnsResponseCode
import com.nexustools.knode.system.dns.KNodeDnsSoaRecordData
import com.nexustools.knode.system.dns.KNodeDnsSrvRecordData
import com.nexustools.knode.system.dns.KNodeDnsTxtRecordData
import com.nexustools.knode.system.dns.KNodeDnsWireCodec
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JvmWireDnsTest {
    private fun bindMatchedUdpAndTcp(): Pair<DatagramSocket, ServerSocket> {
        val localhost = InetAddress.getByName("127.0.0.1")
        repeat(8) {
            val tcp = ServerSocket(0, 50, localhost)
            try {
                val udp = DatagramSocket(tcp.localPort, localhost)
                return udp to tcp
            } catch (_: SocketException) {
                tcp.close()
            }
        }
        error("Unable to bind matched UDP and TCP ports on 127.0.0.1")
    }

    private fun buildResponsePacket(query: KNodeDnsPacket): ByteArray {
        val q = query.questions.first()
        val host = q.name.lowercase()
        if (host.startsWith("nxdomain.")) {
            return KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(
                    id = query.id,
                    isResponse = true,
                    recursionDesired = true,
                    recursionAvailable = true,
                    responseCode = KNodeDnsResponseCode.NXDOMAIN.code,
                    questions = query.questions,
                    answers = emptyList()
                )
            )
        }
        if (host.startsWith("servfail.")) {
            return KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(
                    id = query.id,
                    isResponse = true,
                    recursionDesired = true,
                    recursionAvailable = true,
                    responseCode = KNodeDnsResponseCode.SERVFAIL.code,
                    questions = query.questions,
                    answers = emptyList()
                )
            )
        }
        if (host.startsWith("empty-soa.") && q.type == KNodeDnsRecordType.SOA) {
            return KNodeDnsWireCodec.encodePacket(
                KNodeDnsPacket(
                    id = query.id,
                    isResponse = true,
                    recursionDesired = true,
                    recursionAvailable = true,
                    questions = query.questions,
                    answers = emptyList()
                )
            )
        }
        val answer = when (q.type) {
            KNodeDnsRecordType.A -> KNodeDnsRecord(q.name, 1, ttl = 60, data = KNodeDnsAddressRecordData("93.184.216.34", false))
            KNodeDnsRecordType.AAAA -> KNodeDnsRecord(q.name, 28, ttl = 75, data = KNodeDnsAddressRecordData("2001:db8::42", true))
            KNodeDnsRecordType.MX -> KNodeDnsRecord(q.name, 15, ttl = 120, data = KNodeDnsMxRecordData(10, "mail.example.com"))
            KNodeDnsRecordType.TXT -> KNodeDnsRecord(q.name, 16, ttl = 90, data = KNodeDnsTxtRecordData(listOf("v=spf1 -all")))
            KNodeDnsRecordType.SRV -> KNodeDnsRecord(q.name, 33, ttl = 45, data = KNodeDnsSrvRecordData(1, 5, 443, "srv.example.com"))
            KNodeDnsRecordType.CNAME -> KNodeDnsRecord(q.name, 5, ttl = 30, data = KNodeDnsNameRecordData("alias.example.com"))
            KNodeDnsRecordType.NS -> KNodeDnsRecord(q.name, 2, ttl = 300, data = KNodeDnsNameRecordData("ns1.example.com"))
            KNodeDnsRecordType.PTR -> KNodeDnsRecord(q.name, 12, ttl = 30, data = KNodeDnsNameRecordData("ptr.example.com"))
            KNodeDnsRecordType.SOA -> KNodeDnsRecord(
                q.name,
                6,
                ttl = 600,
                data = KNodeDnsSoaRecordData("ns1.example.com", "hostmaster.example.com", 202601L, 7200, 900, 1209600, 300)
            )
            else -> KNodeDnsRecord(q.name, 12, ttl = 30, data = KNodeDnsNameRecordData("ptr.example.com"))
        }
        return KNodeDnsWireCodec.encodePacket(
            KNodeDnsPacket(
                id = query.id,
                isResponse = true,
                recursionDesired = true,
                recursionAvailable = true,
                questions = query.questions,
                answers = listOf(answer)
            )
        )
    }

    @Test
    fun resolvesAllRecordTypesTcpFallbackErrorsLookupAndResolver() {
        val prevServers = KNodeDns.getServers()
        val (udpSock, tcpSock) = bindMatchedUdpAndTcp()
        udpSock.soTimeout = 200
        tcpSock.soTimeout = 200
        val port = udpSock.localPort
        val stopFlag = AtomicBoolean(false)

        val udpThread = Thread {
            val buf = ByteArray(2048)
            while (!stopFlag.get()) {
                val reqPkt = DatagramPacket(buf, buf.size)
                try {
                    udpSock.receive(reqPkt)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: SocketException) {
                    break
                }
                val query = KNodeDnsWireCodec.decodePacket(buf, 0, reqPkt.length)
                val q = query.questions.first()
                val respBytes = if (q.name.lowercase().startsWith("tcp.")) {
                    KNodeDnsWireCodec.encodePacket(
                        KNodeDnsPacket(
                            id = query.id,
                            isResponse = true,
                            truncated = true,
                            recursionDesired = true,
                            recursionAvailable = true,
                            questions = query.questions,
                            answers = emptyList()
                        )
                    )
                } else {
                    buildResponsePacket(query)
                }
                udpSock.send(DatagramPacket(respBytes, respBytes.size, reqPkt.address, reqPkt.port))
            }
        }.apply {
            isDaemon = true
            start()
        }

        val tcpThread = Thread {
            while (!stopFlag.get()) {
                val client = try {
                    tcpSock.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: SocketException) {
                    break
                }
                client.use { sock ->
                    val ins = sock.getInputStream()
                    val hdr = ByteArray(2)
                    if (ins.read(hdr) == 2) {
                        val len = ((hdr[0].toInt() and 0xFF) shl 8) or (hdr[1].toInt() and 0xFF)
                        val body = ins.readNBytes(len)
                        val query = KNodeDnsWireCodec.decodePacket(body)
                        val respBody = buildResponsePacket(query)
                        val framed = ByteArray(2 + respBody.size)
                        framed[0] = ((respBody.size ushr 8) and 0xFF).toByte()
                        framed[1] = (respBody.size and 0xFF).toByte()
                        respBody.copyInto(framed, 2)
                        sock.getOutputStream().write(framed)
                        sock.getOutputStream().flush()
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            KNodeDns.setServers(listOf("127.0.0.1:$port"))
            val loop = KNodeEventLoop()
            var aRecs: List<KNodeDnsRecordWithTtl>? = null
            var aaaaRecs: List<KNodeDnsRecordWithTtl>? = null
            var tcpRecs: List<KNodeDnsRecordWithTtl>? = null
            var mxRecs: List<KNodeDnsMxRecord>? = null
            var txtRecs: List<List<String>>? = null
            var srvRecs: List<KNodeDnsSrvRecord>? = null
            var cnameRecs: List<String>? = null
            var nsRecs: List<String>? = null
            var ptrRecs: List<String>? = null
            var soaRec: KNodeDnsSoaRecord? = null
            var revV4: List<String>? = null
            var revV6: List<String>? = null
            var genericResolve: List<Any>? = null
            var nxErr: Throwable? = null
            var servfailErr: Throwable? = null
            var enodataErr: Throwable? = null
            var resolverA: List<KNodeDnsRecordWithTtl>? = null

            loop.nextTick {
                KNodeDns.resolve4("example.com", ttl = true).then { aRecs = it }
                KNodeDns.resolve6("example.com", ttl = true).then { aaaaRecs = it }
                KNodeDns.resolve4("tcp.example.com", ttl = false).then { tcpRecs = it }
                KNodeDns.resolveMx("example.com").then { mxRecs = it }
                KNodeDns.resolveTxt("example.com").then { txtRecs = it }
                KNodeDns.resolveSrv("_https._tcp.example.com").then { srvRecs = it }
                KNodeDns.resolveCname("example.com").then { cnameRecs = it }
                KNodeDns.resolveNs("example.com").then { nsRecs = it }
                KNodeDns.resolvePtr("1.2.3.4.in-addr.arpa").then { ptrRecs = it }
                KNodeDns.resolveSoa("example.com").then { soaRec = it }
                KNodeDns.reverse("1.2.3.4").then { revV4 = it }
                KNodeDns.reverse("2001:db8::1").then { revV6 = it }
                KNodeDns.resolve("example.com", "SOA").then { genericResolve = it }

                KNodeDns.resolve4("nxdomain.example.com").catchError { nxErr = it; emptyList() }
                KNodeDns.resolve4("servfail.example.com").catchError { servfailErr = it; emptyList() }
                KNodeDns.resolveSoa("empty-soa.example.com").catchError {
                    enodataErr = it
                    KNodeDnsSoaRecord("", "", 0L, 0, 0, 0, 0)
                }

                val resolver = Resolver(listOf("127.0.0.1:$port"))
                resolver.resolve4("example.com", ttl = false).then { resolverA = it }
                resolver.cancel()
            }
            loop.run()

            assertEquals(listOf(KNodeDnsRecordWithTtl("93.184.216.34", 60)), aRecs)
            assertEquals(listOf(KNodeDnsRecordWithTtl("2001:db8::42", 75)), aaaaRecs)
            assertEquals(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)), tcpRecs)
            assertEquals(listOf(KNodeDnsMxRecord("mail.example.com", 10)), mxRecs)
            assertEquals(listOf(listOf("v=spf1 -all")), txtRecs)
            assertEquals(listOf(KNodeDnsSrvRecord("srv.example.com", 443, 1, 5)), srvRecs)
            assertEquals(listOf("alias.example.com"), cnameRecs)
            assertEquals(listOf("ns1.example.com"), nsRecs)
            assertEquals(listOf("ptr.example.com"), ptrRecs)
            assertEquals(KNodeDnsSoaRecord("ns1.example.com", "hostmaster.example.com", 202601L, 7200, 900, 1209600, 300), soaRec)
            assertEquals(listOf("ptr.example.com"), revV4)
            assertEquals(listOf("ptr.example.com"), revV6)
            assertEquals(1, genericResolve?.size)
            assertEquals("ENOTFOUND", (nxErr as? KNodeSystemException)?.code)
            assertEquals("ESERVFAIL", (servfailErr as? KNodeSystemException)?.code)
            assertEquals("ENODATA", (enodataErr as? KNodeException)?.code)
            assertEquals(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)), resolverA)

            // TCP fallback IOException resilience when TCP port is closed
            tcpSock.close()
            assertEquals(emptyList(), JvmCommonDnsSupport.queryWire("127.0.0.1", port, "tcp.example.com", "A", 1000))
        } finally {
            stopFlag.set(true)
            udpSock.close()
            tcpSock.close()
            KNodeDns.setServers(prevServers)
            udpThread.join(2000)
            tcpThread.join(2000)
        }
    }

    @Test
    fun jvmCommonDnsSupportCoversLookupServicePortsAndErrorBranches() {
        // lookup variants
        val v4Single = JvmCommonDnsSupport.lookup("localhost", KNodeDnsLookupOptions(family = 4, all = false))
        assertEquals(1, v4Single.size)
        assertEquals("127.0.0.1", v4Single.first().address)

        val anyAll: List<KNodeDnsLookupAddress> = JvmCommonDnsSupport.lookup("localhost", KNodeDnsLookupOptions(family = 0, all = true))
        assertTrue(anyAll.isNotEmpty())

        try {
            val v6 = JvmCommonDnsSupport.lookup("::1", KNodeDnsLookupOptions(family = 6, all = false))
            assertEquals(6, v6.first().family)
        } catch (err: KNodeSystemException) {
            assertEquals("ENOTFOUND", err.code)
        }

        assertEquals("ENOTFOUND", assertFailsWith<KNodeSystemException> {
            JvmCommonDnsSupport.lookup("localhost", KNodeDnsLookupOptions(family = 99))
        }.code)
        assertEquals("ENOTFOUND", assertFailsWith<KNodeSystemException> {
            JvmCommonDnsSupport.lookup("nonexistent.invalid.knode.local", KNodeDnsLookupOptions())
        }.code)

        // lookupService standard ports + custom fallback + bounds errors
        val expectedPorts = mapOf(
            21 to "ftp",
            22 to "ssh",
            25 to "smtp",
            53 to "domain",
            80 to "http",
            110 to "pop3",
            143 to "imap",
            443 to "https",
            587 to "submission",
            993 to "imaps",
            995 to "pop3s",
            3306 to "mysql",
            5432 to "postgresql",
            6379 to "redis",
            8080 to "http-alt",
            12345 to "12345"
        )
        for ((p, expectedName) in expectedPorts) {
            val info = JvmCommonDnsSupport.lookupService("127.0.0.1", p)
            assertEquals(expectedName, info.service)
            assertTrue(info.hostname.isNotBlank())
        }
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            JvmCommonDnsSupport.lookupService("127.0.0.1", -1)
        }.code)
        assertEquals("ERR_OUT_OF_RANGE", assertFailsWith<KNodeException> {
            JvmCommonDnsSupport.lookupService("127.0.0.1", 65536)
        }.code)

        assertTrue(JvmDnsBackend().defaultServers().isNotEmpty())
    }
}
