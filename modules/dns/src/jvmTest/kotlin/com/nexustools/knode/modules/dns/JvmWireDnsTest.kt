package com.nexustools.knode.modules.dns

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsRecordWithTtl
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.system.dns.KNodeDnsAddressRecordData
import com.nexustools.knode.system.dns.KNodeDnsMxRecordData
import com.nexustools.knode.system.dns.KNodeDnsNameRecordData
import com.nexustools.knode.system.dns.KNodeDnsPacket
import com.nexustools.knode.system.dns.KNodeDnsRecord
import com.nexustools.knode.system.dns.KNodeDnsRecordType
import com.nexustools.knode.system.dns.KNodeDnsSrvRecordData
import com.nexustools.knode.system.dns.KNodeDnsTxtRecordData
import com.nexustools.knode.system.dns.KNodeDnsWireCodec
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals

class JvmWireDnsTest {
    @Test
    fun resolvesRealWirePacketsOverUdpServer() {
        val prevServers = KNodeDns.getServers()
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { serverSock ->
            serverSock.soTimeout = 5000
            val port = serverSock.localPort
            val serverThread = Thread {
                val buf = ByteArray(2048)
                repeat(4) {
                    val reqPkt = DatagramPacket(buf, buf.size)
                    serverSock.receive(reqPkt)
                    val query = KNodeDnsWireCodec.decodePacket(buf, 0, reqPkt.length)
                    val q = query.questions.first()
                    val answer = when (q.type) {
                        KNodeDnsRecordType.A -> KNodeDnsRecord(q.name, 1, ttl = 60, data = KNodeDnsAddressRecordData("93.184.216.34", false))
                        KNodeDnsRecordType.MX -> KNodeDnsRecord(q.name, 15, ttl = 120, data = KNodeDnsMxRecordData(10, "mail.example.com"))
                        KNodeDnsRecordType.TXT -> KNodeDnsRecord(q.name, 16, ttl = 90, data = KNodeDnsTxtRecordData(listOf("v=spf1 -all")))
                        KNodeDnsRecordType.SRV -> KNodeDnsRecord(q.name, 33, ttl = 45, data = KNodeDnsSrvRecordData(1, 5, 443, "srv.example.com"))
                        else -> KNodeDnsRecord(q.name, 12, ttl = 30, data = KNodeDnsNameRecordData("ptr.example.com"))
                    }
                    val respBytes = KNodeDnsWireCodec.encodePacket(
                        KNodeDnsPacket(
                            id = query.id,
                            isResponse = true,
                            recursionDesired = true,
                            recursionAvailable = true,
                            questions = query.questions,
                            answers = listOf(answer)
                        )
                    )
                    serverSock.send(DatagramPacket(respBytes, respBytes.size, reqPkt.address, reqPkt.port))
                }
            }.apply {
                isDaemon = true
                start()
            }

            try {
                KNodeDns.setServers(listOf("127.0.0.1:$port"))
                val loop = KNodeEventLoop.current()
                var aRecs: List<KNodeDnsRecordWithTtl>? = null
                var mxRecs: List<KNodeDnsMxRecord>? = null
                var txtRecs: List<List<String>>? = null
                var srvRecs: List<KNodeDnsSrvRecord>? = null
                loop.withCurrent {
                    KNodeDns.resolve4("example.com", ttl = true).then { aRecs = it }
                    KNodeDns.resolveMx("example.com").then { mxRecs = it }
                    KNodeDns.resolveTxt("example.com").then { txtRecs = it }
                    KNodeDns.resolveSrv("_https._tcp.example.com").then { srvRecs = it }
                }
                loop.run()
                assertEquals(listOf(KNodeDnsRecordWithTtl("93.184.216.34", 60)), aRecs)
                assertEquals(listOf(KNodeDnsMxRecord("mail.example.com", 10)), mxRecs)
                assertEquals(listOf(listOf("v=spf1 -all")), txtRecs)
                assertEquals(listOf(KNodeDnsSrvRecord("srv.example.com", 443, 1, 5)), srvRecs)
            } finally {
                KNodeDns.setServers(prevServers)
                serverThread.join(2000)
            }
        }
    }
}
