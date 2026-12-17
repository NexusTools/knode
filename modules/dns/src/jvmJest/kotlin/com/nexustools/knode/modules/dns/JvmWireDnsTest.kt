package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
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
    if (host.startsWith("cname.") && q.type == KNodeDnsRecordType.A) {
        return KNodeDnsWireCodec.encodePacket(
            KNodeDnsPacket(
                id = query.id,
                isResponse = true,
                recursionDesired = true,
                recursionAvailable = true,
                questions = query.questions,
                answers = listOf(KNodeDnsRecord(q.name, 5, ttl = 60, data = KNodeDnsNameRecordData("target.example.com")))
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

private inline fun captureJvmDnsCode(block: () -> Unit): String? {
    return try {
        block()
        null
    } catch (err: KNodeException) {
        err.code
    }
}

@JestSuite("JvmWireDns")
val jvmWireDnsSuite = jestSuite("JvmWireDns") {
    describe("JvmWireDns") {
        it("resolvesAllRecordTypesTcpFallbackErrorsLookupAndResolver") {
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
                    } else if (q.name.lowercase().startsWith("badid.")) {
                        KNodeDnsWireCodec.encodePacket(
                            KNodeDnsPacket(
                                id = query.id xor 1,
                                isResponse = true,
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
                            val out = sock.getOutputStream()
                            if (query.questions.first().name.lowercase() == "tcp.split.example.com") {
                                out.write(framed, 0, 1)
                                out.flush()
                                Thread.sleep(10)
                                out.write(framed, 1, 5)
                                out.flush()
                                Thread.sleep(10)
                                out.write(framed, 6, framed.size - 6)
                            } else {
                                out.write(framed)
                            }
                            out.flush()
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
                var aViaCname: List<KNodeDnsRecordWithTtl>? = null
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
                    KNodeDns.resolve4("cname.example.com", ttl = false).then { aViaCname = it }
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

                expect(aRecs).toEqual(listOf(KNodeDnsRecordWithTtl("93.184.216.34", 60)))
                expect(aViaCname).toEqual(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)))
                expect(aaaaRecs).toEqual(listOf(KNodeDnsRecordWithTtl("2001:db8::42", 75)))
                expect(tcpRecs).toEqual(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)))
                val tcpSplitRecs = JvmCommonDnsSupport.queryWire("127.0.0.1", port, "tcp.split.example.com", "A", 1000)
                expect(tcpSplitRecs.firstOrNull()?.address).toBe("93.184.216.34")
                expect(captureJvmDnsCode {
                    JvmCommonDnsSupport.queryWire("127.0.0.1", port, "badid.example.com", "A", 1000)
                }).toBe("EBADRESP")
                KNodeDns.setServers(emptyList())
                expect(captureJvmDnsCode {
                    val l2 = KNodeEventLoop()
                    val prev = KNodeEventLoop.setCurrent(l2)
                    var emptySrvErr: Throwable? = null
                    try {
                        l2.withCurrent {
                            KNodeDns.resolve4("example.com").catchError { emptySrvErr = it; emptyList() }
                        }
                        l2.run()
                    } finally {
                        KNodeEventLoop.setCurrent(prev)
                    }
                    throw (emptySrvErr ?: AssertionError("Expected ESERVFAIL"))
                }).toBe("ESERVFAIL")
                expect(mxRecs).toEqual(listOf(KNodeDnsMxRecord("mail.example.com", 10)))
                expect(txtRecs).toEqual(listOf(listOf("v=spf1 -all")))
                expect(srvRecs).toEqual(listOf(KNodeDnsSrvRecord("srv.example.com", 443, 1, 5)))
                expect(cnameRecs).toEqual(listOf("alias.example.com"))
                expect(nsRecs).toEqual(listOf("ns1.example.com"))
                expect(ptrRecs).toEqual(listOf("ptr.example.com"))
                expect(soaRec).toEqual(KNodeDnsSoaRecord("ns1.example.com", "hostmaster.example.com", 202601L, 7200, 900, 1209600, 300))
                expect(revV4).toEqual(listOf("ptr.example.com"))
                expect(revV6).toEqual(listOf("ptr.example.com"))
                expect(genericResolve?.size).toBe(1)
                expect((nxErr as? KNodeSystemException)?.code).toBe("ENOTFOUND")
                expect((servfailErr as? KNodeSystemException)?.code).toBe("ESERVFAIL")
                expect((enodataErr as? KNodeException)?.code).toBe("ENODATA")
                expect(resolverA).toEqual(listOf(KNodeDnsRecordWithTtl("93.184.216.34", null)))

                // TCP fallback IOException resilience when TCP port is closed
                tcpSock.close()
                expect(JvmCommonDnsSupport.queryWire("127.0.0.1", port, "tcp.example.com", "A", 1000))
                    .toEqual(emptyList<DnsWireAnswer>())
            } finally {
                stopFlag.set(true)
                udpSock.close()
                tcpSock.close()
                KNodeDns.setServers(prevServers)
                udpThread.join(2000)
                tcpThread.join(2000)
            }
        }

        it("jvmCommonDnsSupportCoversLookupServicePortsAndErrorBranches") {
            // lookup variants
            val v4Single = JvmCommonDnsSupport.lookup("localhost", KNodeDnsLookupOptions(family = 4, all = false))
            expect(v4Single.size).toBe(1)
            expect(v4Single.first().address).toBe("127.0.0.1")

            val anyAll: List<KNodeDnsLookupAddress> = JvmCommonDnsSupport.lookup("localhost", KNodeDnsLookupOptions(family = 0, all = true))
            expect(anyAll.isNotEmpty()).toBe(true)

            try {
                val v6 = JvmCommonDnsSupport.lookup("::1", KNodeDnsLookupOptions(family = 6, all = false))
                expect(v6.first().family).toBe(6)
            } catch (err: KNodeSystemException) {
                expect(err.code).toBe("ENOTFOUND")
            }

            expect(
                captureJvmDnsCode {
                    JvmCommonDnsSupport.lookup("localhost", KNodeDnsLookupOptions(family = 99))
                }
            ).toBe("ENOTFOUND")
            expect(
                captureJvmDnsCode {
                    JvmCommonDnsSupport.lookup("nonexistent.invalid.knode.local", KNodeDnsLookupOptions())
                }
            ).toBe("ENOTFOUND")

            // lookupService queries OS services database + numeric fallback + bounds errors
            val servicesFile = listOfNotNull(
                java.io.File("/etc/services"),
                System.getenv("SystemRoot")?.let { java.io.File(it, "System32/drivers/etc/services") }
            ).firstOrNull { it.isFile && it.canRead() }
            if (servicesFile != null) {
                expect(JvmCommonDnsSupport.lookupService("127.0.0.1", 22).service).toBe("ssh")
                expect(JvmCommonDnsSupport.lookupService("127.0.0.1", 80).service).toBe("http")
                expect(JvmCommonDnsSupport.lookupService("127.0.0.1", 443).service).toBe("https")
            }
            val unassignedPort = if (servicesFile != null) {
                val lines = servicesFile.readLines()
                (59000..65000).firstOrNull { candidate ->
                    val sp = " $candidate/"
                    val tab = "\t$candidate/"
                    lines.none { line ->
                        val body = line.substringBefore('#')
                        body.contains(sp) || body.contains(tab)
                    }
                } ?: 59999
            } else {
                59999
            }
            val customInfo = JvmCommonDnsSupport.lookupService("127.0.0.1", unassignedPort)
            expect(customInfo.service).toBe(unassignedPort.toString())
            expect(customInfo.hostname.isNotBlank()).toBe(true)
            expect(
                captureJvmDnsCode {
                    JvmCommonDnsSupport.lookupService("127.0.0.1", -1)
                }
            ).toBe("ERR_OUT_OF_RANGE")
            expect(
                captureJvmDnsCode {
                    JvmCommonDnsSupport.lookupService("127.0.0.1", 65536)
                }
            ).toBe("ERR_OUT_OF_RANGE")

            expect(PlatformDns.defaultServers().isNotEmpty()).toBe(true)
        }

        it("resolverClassAndKNodeDnsPromisesCoverAllResolveOverloadsAndScopedServers") {
            val (udpServer, tcpServer) = bindMatchedUdpAndTcp()
            val stopFlag = AtomicBoolean(false)
            val udpThread = Thread {
                val buf = ByteArray(1500)
                while (!stopFlag.get()) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        udpServer.soTimeout = 50
                        udpServer.receive(packet)
                        val reqBytes = packet.data.copyOf(packet.length)
                        val query = KNodeDnsWireCodec.decodePacket(reqBytes)
                        val respBytes = buildResponsePacket(query)
                        udpServer.send(DatagramPacket(respBytes, respBytes.size, packet.address, packet.port))
                    } catch (_: SocketTimeoutException) {
                    } catch (_: SocketException) {
                        break
                    }
                }
            }.apply { isDaemon = true; start() }

            val prevServers = KNodeDns.getServers()
            val serverEndpoint = "127.0.0.1:${udpServer.localPort}"
            try {
                // Set global servers to [serverEndpoint, serverEndpoint] so Resolver's scoped server
                // differs from prev (triggering both branches of Resolver.withScopedServers) while both stay local.
                KNodeDns.setServers(listOf(serverEndpoint, serverEndpoint))
                val resolver = Resolver(listOf(serverEndpoint))
                expect(resolver.getServers()).toEqual(listOf(serverEndpoint))
                expect(captureJvmDnsCode { resolver.setServers(listOf("[bad")) }).toBe("ERR_INVALID_ARG_VALUE")
                resolver.setServers(listOf(serverEndpoint))

                val loop = KNodeEventLoop()
                val prevLoop = KNodeEventLoop.setCurrent(loop)
                var resAny: List<Any>? = null
                var res4: List<KNodeDnsRecordWithTtl>? = null
                var res6: List<KNodeDnsRecordWithTtl>? = null
                var resMx: List<KNodeDnsMxRecord>? = null
                var resTxt: List<List<String>>? = null
                var resSrv: List<KNodeDnsSrvRecord>? = null
                var resCname: List<String>? = null
                var resNs: List<String>? = null
                var resPtr: List<String>? = null
                var resSoa: KNodeDnsSoaRecord? = null
                var resRev: List<String>? = null
                var promA: List<Any>? = null
                var prom4: List<KNodeDnsRecordWithTtl>? = null
                var prom6: List<KNodeDnsRecordWithTtl>? = null
                var promMx: List<KNodeDnsMxRecord>? = null
                var promTxt: List<List<String>>? = null
                var promSrv: List<KNodeDnsSrvRecord>? = null
                var promCname: List<String>? = null
                var promNs: List<String>? = null
                var promPtr: List<String>? = null
                var promSoa: KNodeDnsSoaRecord? = null
                var promRev: List<String>? = null
                var promLookup: List<KNodeDnsLookupAddress>? = null
                var promLookupAll: List<KNodeDnsLookupAddress>? = null
                var promSvc: com.nexustools.knode.model.KNodeDnsServiceInfo? = null
                var failure: Throwable? = null
                try {
                    loop.withCurrent {
                        resolver.resolve("example.test", "A").then { resAny = it }.catchError { failure = it }
                        resolver.resolve4("example.test", ttl = true).then { res4 = it }.catchError { failure = it }
                        resolver.resolve6("example.test", ttl = true).then { res6 = it }.catchError { failure = it }
                        resolver.resolveMx("example.test").then { resMx = it }.catchError { failure = it }
                        resolver.resolveTxt("example.test").then { resTxt = it }.catchError { failure = it }
                        resolver.resolveSrv("example.test").then { resSrv = it }.catchError { failure = it }
                        resolver.resolveCname("example.test").then { resCname = it }.catchError { failure = it }
                        resolver.resolveNs("example.test").then { resNs = it }.catchError { failure = it }
                        resolver.resolvePtr("example.test").then { resPtr = it }.catchError { failure = it }
                        resolver.resolveSoa("example.test").then { resSoa = it }.catchError { failure = it }
                        resolver.reverse("192.0.2.10").then { resRev = it }.catchError { failure = it }
                    }
                    loop.run()
                    // Verify Resolver restored KNodeDns global servers after scoped calls
                    expect(KNodeDns.getServers()).toEqual(listOf(serverEndpoint, serverEndpoint))

                    KNodeDnsPromises.setServers(listOf(serverEndpoint))
                    expect(KNodeDnsPromises.getServers()).toEqual(listOf(serverEndpoint))
                    loop.withCurrent {
                        KNodeDnsPromises.lookup("localhost").then { promLookup = it }.catchError { failure = it }
                        KNodeDnsPromises.lookup("localhost", KNodeDnsLookupOptions(all = true)).then { promLookupAll = it }.catchError { failure = it }
                        KNodeDnsPromises.lookupService("127.0.0.1", 80).then { promSvc = it }.catchError { failure = it }
                        KNodeDnsPromises.resolve("example.test", "A").then { promA = it }.catchError { failure = it }
                        KNodeDnsPromises.resolve4("example.test", ttl = true).then { prom4 = it }.catchError { failure = it }
                        KNodeDnsPromises.resolve6("example.test", ttl = true).then { prom6 = it }.catchError { failure = it }
                        KNodeDnsPromises.resolveMx("example.test").then { promMx = it }.catchError { failure = it }
                        KNodeDnsPromises.resolveTxt("example.test").then { promTxt = it }.catchError { failure = it }
                        KNodeDnsPromises.resolveSrv("example.test").then { promSrv = it }.catchError { failure = it }
                        KNodeDnsPromises.resolveCname("example.test").then { promCname = it }.catchError { failure = it }
                        KNodeDnsPromises.resolveNs("example.test").then { promNs = it }.catchError { failure = it }
                        KNodeDnsPromises.resolvePtr("example.test").then { promPtr = it }.catchError { failure = it }
                        KNodeDnsPromises.resolveSoa("example.test").then { promSoa = it }.catchError { failure = it }
                        KNodeDnsPromises.reverse("192.0.2.10").then { promRev = it }.catchError { failure = it }
                    }
                    loop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prevLoop)
                }
                failure?.let { throw it }

                expect(resAny?.isNotEmpty()).toBe(true)
                expect(res4?.first()?.address).toBe("93.184.216.34")
                expect(res6?.first()?.address).toBe("2001:db8::42")
                expect(resMx?.first()?.exchange).toBe("mail.example.com")
                expect(resTxt?.first()).toEqual(listOf("v=spf1 -all"))
                expect(resSrv?.first()?.name).toBe("srv.example.com")
                expect(resCname).toEqual(listOf("alias.example.com"))
                expect(resNs).toEqual(listOf("ns1.example.com"))
                expect(resPtr).toEqual(listOf("ptr.example.com"))
                expect(resSoa?.nsname).toBe("ns1.example.com")
                expect(resRev).toEqual(listOf("ptr.example.com"))

                expect(promLookup?.firstOrNull()?.address).toBe("127.0.0.1")
                expect(promLookupAll?.isNotEmpty()).toBe(true)
                expect(promSvc?.hostname?.isNotBlank()).toBe(true)
                expect(promA?.isNotEmpty()).toBe(true)
                expect(prom4?.first()?.address).toBe("93.184.216.34")
                expect(prom6?.first()?.address).toBe("2001:db8::42")
                expect(promMx?.first()?.priority).toBe(10)
                expect(promTxt?.first()).toEqual(listOf("v=spf1 -all"))
                expect(promSrv?.first()?.port).toBe(443)
                expect(promCname).toEqual(listOf("alias.example.com"))
                expect(promNs).toEqual(listOf("ns1.example.com"))
                expect(promPtr).toEqual(listOf("ptr.example.com"))
                expect(promSoa?.hostmaster).toBe("hostmaster.example.com")
                expect(promRev).toEqual(listOf("ptr.example.com"))

                resolver.cancel()
            } finally {
                stopFlag.set(true)
                udpServer.close()
                tcpServer.close()
                KNodeDns.setServers(prevServers)
                udpThread.join(2000)
            }
        }
    }
}
