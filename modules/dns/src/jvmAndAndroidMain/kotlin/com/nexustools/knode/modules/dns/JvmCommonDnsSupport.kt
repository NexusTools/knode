package com.nexustools.knode.modules.dns

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeDnsLookupAddress
import com.nexustools.knode.model.KNodeDnsLookupOptions
import com.nexustools.knode.model.KNodeDnsMxRecord
import com.nexustools.knode.model.KNodeDnsServiceInfo
import com.nexustools.knode.model.KNodeDnsSoaRecord
import com.nexustools.knode.model.KNodeDnsSrvRecord
import com.nexustools.knode.promise.KNodePromise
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
import com.nexustools.knode.system.io.KNodeIoDispatcher
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.security.SecureRandom

internal object JvmCommonDnsSupport {
    private val secureRandom by lazy { SecureRandom() }
    private val servicesByPort: Map<Int, String> by lazy { loadSystemServicesByPort() }

    private fun nextRandomQueryId(): Int {
        while (true) {
            val id = secureRandom.nextInt(0x10000)
            if (id != 0) return id
        }
    }

    fun defaultServersFromJvm(): List<String> {
        val resolv = File("/etc/resolv.conf")
        if (resolv.canRead()) {
            val parsed = DnsServerParser.parseResolvConfText(resolv.readText())
            if (parsed.isNotEmpty()) return parsed
        }
        return queryJndiDnsServers()
    }

    private fun queryJndiDnsServers(): List<String> {
        val ctxClass = try {
            Class.forName("javax.naming.directory.InitialDirContext")
        } catch (_: ClassNotFoundException) {
            return emptyList()
        } catch (_: LinkageError) {
            return emptyList()
        }
        val env = java.util.Hashtable<String, String>()
        env["java.naming.factory.initial"] = "com.sun.jndi.dns.DnsContextFactory"
        env["java.naming.provider.url"] = "dns:"
        val ctor = ctxClass.getConstructor(java.util.Hashtable::class.java)
        val ctx = try {
            ctor.newInstance(env)
        } catch (_: Exception) {
            return emptyList()
        }
        try {
            val getEnv = ctxClass.getMethod("getEnvironment")
            val resultEnv = getEnv.invoke(ctx) as? java.util.Hashtable<*, *> ?: return emptyList()
            val rawUrl = resultEnv["java.naming.provider.url"] as? String ?: return emptyList()
            return rawUrl
                .split(Regex("\\s+"))
                .map { token -> token.removePrefix("dns://").trimEnd('/') }
                .filter { it.isNotBlank() }
        } finally {
            try {
                ctxClass.getMethod("close").invoke(ctx)
            } catch (_: Exception) {
                // ignore close errors on reflection fallback
            }
        }
    }

    fun lookup(hostname: String, options: KNodeDnsLookupOptions): List<KNodeDnsLookupAddress> {
        val raw = try {
            InetAddress.getAllByName(hostname)
        } catch (err: UnknownHostException) {
            throw KNodeSystemException(
                code = "ENOTFOUND",
                errno = -3008,
                syscall = "getaddrinfo",
                message = "getaddrinfo ENOTFOUND $hostname: ${err.message}"
            )
        }
        val mapped = raw.mapNotNull { addr ->
            when (addr) {
                is Inet4Address -> if (options.family == 0 || options.family == 4) {
                    KNodeDnsLookupAddress(addr.hostAddress!!, 4)
                } else null
                is Inet6Address -> if (options.family == 0 || options.family == 6) {
                    val host = addr.hostAddress!!
                    val clean = host.indexOf('%').let { idx -> if (idx >= 0) host.substring(0, idx) else host }
                    KNodeDnsLookupAddress(clean, 6)
                } else null
                else -> null
            }
        }
        if (mapped.isEmpty()) {
            throw KNodeSystemException(
                code = "ENOTFOUND",
                errno = -3008,
                syscall = "getaddrinfo",
                message = "getaddrinfo ENOTFOUND $hostname"
            )
        }
        return if (options.all) mapped else listOf(mapped.first())
    }

    fun lookupService(address: String, port: Int): KNodeDnsServiceInfo {
        if (port !in 0..65535) {
            throw KNodeException("Port $port out of range [0, 65535]", code = "ERR_OUT_OF_RANGE")
        }
        val inet = InetAddress.getByName(address)
        val hostname = inet.canonicalHostName
        val service = servicesByPort[port] ?: port.toString()
        return KNodeDnsServiceInfo(hostname = hostname, service = service)
    }

    fun queryWire(
        serverHost: String,
        serverPort: Int,
        hostname: String,
        rrtype: String,
        timeoutMs: Int
    ): List<DnsWireAnswer> {
        val type = KNodeDnsRecordType.valueOf(rrtype.trim().uppercase())
        val queryId = nextRandomQueryId()
        val requestBytes = KNodeDnsWireCodec.encodeQuery(queryId, hostname, type, recursionDesired = true)
        val serverInet = InetAddress.getByName(serverHost)
        val endpoint = InetSocketAddress(serverInet, serverPort)

        var responsePacket = sendUdpDns(endpoint, requestBytes, timeoutMs)
        if (responsePacket.id != queryId) {
            throw KNodeSystemException(
                "EBADRESP",
                -3000,
                "query$rrtype",
                "query$rrtype DNS transaction ID mismatch (expected $queryId, got ${responsePacket.id})"
            )
        }
        if (responsePacket.truncated) {
            responsePacket = sendTcpDns(endpoint, responsePacket, queryId, hostname, type, timeoutMs)
            if (responsePacket.id != queryId) {
                throw KNodeSystemException(
                    "EBADRESP",
                    -3000,
                    "query$rrtype",
                    "query$rrtype DNS transaction ID mismatch (expected $queryId, got ${responsePacket.id})"
                )
            }
        }

        val rcode = KNodeDnsResponseCode.fromCode(responsePacket.responseCode)
        if (rcode == KNodeDnsResponseCode.NXDOMAIN) {
            throw KNodeSystemException("ENOTFOUND", -3008, "query$rrtype", "query$rrtype ENOTFOUND $hostname")
        }
        if (rcode != KNodeDnsResponseCode.NOERROR) {
            throw KNodeSystemException("ESERVFAIL", -3001, "query$rrtype", "query$rrtype ${rcode.name} $hostname")
        }

        return responsePacket.answers.map { rr ->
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
    }

    private fun sendUdpDns(endpoint: InetSocketAddress, requestBytes: ByteArray, timeoutMs: Int): KNodeDnsPacket {
        DatagramSocket().use { socket ->
            socket.soTimeout = timeoutMs
            val outPkt = DatagramPacket(requestBytes, requestBytes.size, endpoint)
            socket.send(outPkt)
            val rxBuf = ByteArray(4096)
            val inPkt = DatagramPacket(rxBuf, rxBuf.size)
            socket.receive(inPkt)
            return KNodeDnsWireCodec.decodePacket(rxBuf, 0, inPkt.length)
        }
    }

    private fun sendTcpDns(
        endpoint: InetSocketAddress,
        fallback: KNodeDnsPacket,
        queryId: Int,
        hostname: String,
        type: KNodeDnsRecordType,
        timeoutMs: Int
    ): KNodeDnsPacket {
        val raw = KNodeDnsWireCodec.encodeQuery(queryId, hostname, type, recursionDesired = true)
        val framed = ByteArray(2 + raw.size)
        framed[0] = ((raw.size ushr 8) and 0xFF).toByte()
        framed[1] = (raw.size and 0xFF).toByte()
        raw.copyInto(framed, 2)
        return try {
            Socket().use { sock ->
                sock.soTimeout = timeoutMs
                sock.connect(endpoint, timeoutMs)
                sock.getOutputStream().write(framed)
                sock.getOutputStream().flush()
                val ins = sock.getInputStream()
                val hdr = readExactly(ins, 2) ?: return fallback
                val len = ((hdr[0].toInt() and 0xFF) shl 8) or (hdr[1].toInt() and 0xFF)
                if (len <= 0) return fallback
                val body = readExactly(ins, len) ?: return fallback
                KNodeDnsWireCodec.decodePacket(body)
            }
        } catch (_: IOException) {
            fallback
        }
    }

    private fun readExactly(ins: InputStream, length: Int): ByteArray? {
        val buf = ByteArray(length)
        var off = 0
        while (off < length) {
            val n = ins.read(buf, off, length - off)
            if (n <= 0) return null
            off += n
        }
        return buf
    }

    fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    private fun loadSystemServicesByPort(): Map<Int, String> {
        val candidates = buildList {
            add(File("/etc/services"))
            System.getenv("SystemRoot")?.takeIf { it.isNotBlank() }?.let { root ->
                add(File(root, "System32\\drivers\\etc\\services"))
            }
        }
        val file = candidates.firstOrNull { it.isFile && it.canRead() } ?: return emptyMap()
        val map = LinkedHashMap<Int, String>()
        try {
            file.forEachLine { rawLine ->
                val line = rawLine.substringBefore('#').trim()
                if (line.isEmpty()) return@forEachLine
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 2) return@forEachLine
                val name = parts[0]
                val slash = parts[1].indexOf('/')
                if (slash <= 0) return@forEachLine
                val port = parts[1].substring(0, slash).toIntOrNull() ?: return@forEachLine
                val proto = parts[1].substring(slash + 1).lowercase()
                if (proto == "tcp" || !map.containsKey(port)) {
                    map[port] = name
                }
            }
        } catch (_: IOException) {
            return map
        }
        return map
    }
}
