package com.nexustools.knode.system.dns

import com.nexustools.knode.exception.KNodeException

/**
 * RFC 1035 / 3596 / 2782 / 3403 / 6844 DNS UDP & TCP wire packet builder and parser.
 *
 * Supports `A`, `AAAA`, `SRV`, `TXT`, `MX`, `CNAME`, `PTR`, `NS`, `SOA`, `CAA`, and `NAPTR`
 * records with RFC 1035 name compression, pointer cycle validation, and 2-byte TCP message framing.
 */
object KNodeDnsWireCodec {
    private const val HEADER_SIZE = 12
    private const val MAX_POINTER_JUMPS = 16

    fun encodeQuery(
        id: Int,
        name: String,
        recordType: KNodeDnsRecordType,
        recursionDesired: Boolean = true
    ): ByteArray {
        val packet = KNodeDnsPacket(
            id = id and 0xFFFF,
            isResponse = false,
            recursionDesired = recursionDesired,
            questions = listOf(KNodeDnsQuestion(name = name, typeCode = recordType.code, qclass = 1))
        )
        return encodePacket(packet)
    }

    fun encodeTcpPacket(packet: KNodeDnsPacket, useCompression: Boolean = true): ByteArray {
        val udp = encodePacket(packet, useCompression)
        val out = ByteArray(2 + udp.size)
        out[0] = ((udp.size ushr 8) and 0xFF).toByte()
        out[1] = (udp.size and 0xFF).toByte()
        udp.copyInto(out, destinationOffset = 2)
        return out
    }

    fun tryDecodeTcpPacket(buffer: ByteArray, offset: Int = 0, length: Int = buffer.size - offset): Pair<KNodeDnsPacket, Int>? {
        if (offset < 0 || length < 0 || offset + length > buffer.size) {
            throw dnsError("Invalid DNS TCP slice offset=$offset length=$length size=${buffer.size}")
        }
        if (length < 2) return null
        val msgLen = ((buffer[offset].toInt() and 0xFF) shl 8) or (buffer[offset + 1].toInt() and 0xFF)
        if (length < 2 + msgLen) return null
        val packet = decodePacket(buffer, offset + 2, msgLen)
        return packet to (2 + msgLen)
    }

    fun encodePacket(packet: KNodeDnsPacket, useCompression: Boolean = true): ByteArray {
        val writer = WireWriter(256)
        val compressionOffsets = if (useCompression) HashMap<String, Int>() else null

        writer.writeUInt16(packet.id and 0xFFFF)
        var flags = 0
        if (packet.isResponse) flags = flags or 0x8000
        flags = flags or ((packet.opcode and 0x0F) shl 11)
        if (packet.authoritativeAnswer) flags = flags or 0x0400
        if (packet.truncated) flags = flags or 0x0200
        if (packet.recursionDesired) flags = flags or 0x0100
        if (packet.recursionAvailable) flags = flags or 0x0080
        flags = flags or (packet.responseCode and 0x0F)
        writer.writeUInt16(flags)

        writer.writeUInt16(packet.questions.size)
        writer.writeUInt16(packet.answers.size)
        writer.writeUInt16(packet.authorities.size)
        writer.writeUInt16(packet.additionals.size)

        for (q in packet.questions) {
            writeName(writer, q.name, compressionOffsets)
            writer.writeUInt16(q.typeCode)
            writer.writeUInt16(q.qclass)
        }
        for (rr in packet.answers) {
            writeResourceRecord(writer, rr, compressionOffsets)
        }
        for (rr in packet.authorities) {
            writeResourceRecord(writer, rr, compressionOffsets)
        }
        for (rr in packet.additionals) {
            writeResourceRecord(writer, rr, compressionOffsets)
        }
        return writer.toByteArray()
    }

    fun decodePacket(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): KNodeDnsPacket {
        if (offset < 0 || length < 0 || offset + length > data.size) {
            throw dnsError("Invalid DNS packet slice offset=$offset length=$length size=${data.size}")
        }
        if (length < HEADER_SIZE) {
            throw dnsError("Truncated DNS header ($length bytes)")
        }
        val packetBytes = if (offset == 0 && length == data.size) data else data.copyOfRange(offset, offset + length)
        val id = readUInt16(packetBytes, 0)
        val flags = readUInt16(packetBytes, 2)
        val qdCount = readUInt16(packetBytes, 4)
        val anCount = readUInt16(packetBytes, 6)
        val nsCount = readUInt16(packetBytes, 8)
        val arCount = readUInt16(packetBytes, 10)

        var cursor = HEADER_SIZE
        val questions = ArrayList<KNodeDnsQuestion>(qdCount)
        repeat(qdCount) {
            val (qname, nextPos) = readName(packetBytes, cursor)
            cursor = nextPos
            if (cursor + 4 > packetBytes.size) {
                throw dnsError("Truncated DNS question entry")
            }
            val qtype = readUInt16(packetBytes, cursor)
            val qclass = readUInt16(packetBytes, cursor + 2)
            cursor += 4
            questions.add(KNodeDnsQuestion(qname, qtype, qclass))
        }

        val answers = ArrayList<KNodeDnsRecord>(anCount)
        repeat(anCount) {
            val (rec, nextPos) = readResourceRecord(packetBytes, cursor)
            answers.add(rec)
            cursor = nextPos
        }

        val authorities = ArrayList<KNodeDnsRecord>(nsCount)
        repeat(nsCount) {
            val (rec, nextPos) = readResourceRecord(packetBytes, cursor)
            authorities.add(rec)
            cursor = nextPos
        }

        val additionals = ArrayList<KNodeDnsRecord>(arCount)
        repeat(arCount) {
            val (rec, nextPos) = readResourceRecord(packetBytes, cursor)
            additionals.add(rec)
            cursor = nextPos
        }

        return KNodeDnsPacket(
            id = id,
            isResponse = (flags and 0x8000) != 0,
            opcode = (flags ushr 11) and 0x0F,
            authoritativeAnswer = (flags and 0x0400) != 0,
            truncated = (flags and 0x0200) != 0,
            recursionDesired = (flags and 0x0100) != 0,
            recursionAvailable = (flags and 0x0080) != 0,
            responseCode = flags and 0x0F,
            questions = questions,
            answers = answers,
            authorities = authorities,
            additionals = additionals
        )
    }

    private fun writeResourceRecord(
        writer: WireWriter,
        record: KNodeDnsRecord,
        compressionOffsets: MutableMap<String, Int>?
    ) {
        writeName(writer, record.name, compressionOffsets)
        writer.writeUInt16(record.typeCode)
        writer.writeUInt16(record.rclass)
        writer.writeUInt32(record.ttl)

        val rdLengthPos = writer.size
        writer.writeUInt16(0) // placeholder
        val rdataStart = writer.size

        when (val payload = record.data) {
            is KNodeDnsAddressRecordData -> {
                if (payload.isIpv6 || record.typeCode == KNodeDnsRecordType.AAAA.code) {
                    writer.writeBytes(parseIpv6(payload.address))
                } else {
                    writer.writeBytes(parseIpv4(payload.address))
                }
            }
            is KNodeDnsNameRecordData -> writeName(writer, payload.domainName, compressionOffsets)
            is KNodeDnsMxRecordData -> {
                writer.writeUInt16(payload.preference)
                writeName(writer, payload.exchange, compressionOffsets)
            }
            is KNodeDnsTxtRecordData -> {
                if (payload.entries.isEmpty()) {
                    writer.writeByte(0)
                } else {
                    for (entry in payload.entries) {
                        writeCharacterString(writer, entry)
                    }
                }
            }
            is KNodeDnsSrvRecordData -> {
                writer.writeUInt16(payload.priority)
                writer.writeUInt16(payload.weight)
                writer.writeUInt16(payload.port)
                writeName(writer, payload.target, compressionOffsets)
            }
            is KNodeDnsSoaRecordData -> {
                writeName(writer, payload.mname, compressionOffsets)
                writeName(writer, payload.rname, compressionOffsets)
                writer.writeUInt32(payload.serial)
                writer.writeUInt32(payload.refresh.toLong() and 0xFFFF_FFFFL)
                writer.writeUInt32(payload.retry.toLong() and 0xFFFF_FFFFL)
                writer.writeUInt32(payload.expire.toLong() and 0xFFFF_FFFFL)
                writer.writeUInt32(payload.minimum)
            }
            is KNodeDnsCaaRecordData -> {
                writer.writeByte(payload.flags and 0xFF)
                val tagBytes = payload.tag.encodeToByteArray()
                if (tagBytes.isEmpty() || tagBytes.size > 255) {
                    throw dnsError("Invalid CAA tag length: ${tagBytes.size}")
                }
                writer.writeByte(tagBytes.size)
                writer.writeBytes(tagBytes)
                writer.writeBytes(payload.value.encodeToByteArray())
            }
            is KNodeDnsNaptrRecordData -> {
                writer.writeUInt16(payload.order)
                writer.writeUInt16(payload.preference)
                writeCharacterString(writer, payload.flags)
                writeCharacterString(writer, payload.services)
                writeCharacterString(writer, payload.regexp)
                writeName(writer, payload.replacement, compressionOffsets = null)
            }
            is KNodeDnsRawRecordData -> writer.writeBytes(payload.rawBytes)
        }

        val rdataLen = writer.size - rdataStart
        writer.patchUInt16(rdLengthPos, rdataLen)
    }

    private fun readResourceRecord(packet: ByteArray, offset: Int): Pair<KNodeDnsRecord, Int> {
        val (name, afterName) = readName(packet, offset)
        if (afterName + 10 > packet.size) {
            throw dnsError("Truncated DNS resource record header")
        }
        val typeCode = readUInt16(packet, afterName)
        val rclass = readUInt16(packet, afterName + 2)
        val ttl = readUInt32(packet, afterName + 4)
        val rdLength = readUInt16(packet, afterName + 8)
        val rdataStart = afterName + 10
        val rdataEnd = rdataStart + rdLength
        if (rdataEnd > packet.size) {
            throw dnsError("Truncated DNS RDATA (expected $rdLength bytes at $rdataStart, packet=${packet.size})")
        }

        val data: KNodeDnsRecordData = when (KNodeDnsRecordType.fromCode(typeCode)) {
            KNodeDnsRecordType.A -> {
                if (rdLength != 4) throw dnsError("Invalid A RDATA length: $rdLength")
                KNodeDnsAddressRecordData(formatIpv4(packet, rdataStart), isIpv6 = false)
            }
            KNodeDnsRecordType.AAAA -> {
                if (rdLength != 16) throw dnsError("Invalid AAAA RDATA length: $rdLength")
                KNodeDnsAddressRecordData(formatIpv6(packet, rdataStart), isIpv6 = true)
            }
            KNodeDnsRecordType.NS, KNodeDnsRecordType.CNAME, KNodeDnsRecordType.PTR -> {
                val (target, _) = readName(packet, rdataStart)
                KNodeDnsNameRecordData(target)
            }
            KNodeDnsRecordType.MX -> {
                if (rdLength < 3) throw dnsError("Truncated MX RDATA ($rdLength bytes)")
                val pref = readUInt16(packet, rdataStart)
                val (exchange, _) = readName(packet, rdataStart + 2)
                KNodeDnsMxRecordData(pref, exchange)
            }
            KNodeDnsRecordType.TXT -> {
                val entries = ArrayList<String>()
                var p = rdataStart
                while (p < rdataEnd) {
                    val strLen = packet[p++].toInt() and 0xFF
                    if (p + strLen > rdataEnd) {
                        throw dnsError("Truncated TXT character-string in DNS record")
                    }
                    entries.add(packet.decodeToString(startIndex = p, endIndex = p + strLen))
                    p += strLen
                }
                KNodeDnsTxtRecordData(entries)
            }
            KNodeDnsRecordType.SRV -> {
                if (rdLength < 7) throw dnsError("Truncated SRV RDATA ($rdLength bytes)")
                val priority = readUInt16(packet, rdataStart)
                val weight = readUInt16(packet, rdataStart + 2)
                val port = readUInt16(packet, rdataStart + 4)
                val (target, _) = readName(packet, rdataStart + 6)
                KNodeDnsSrvRecordData(priority, weight, port, target)
            }
            KNodeDnsRecordType.SOA -> {
                val (mname, afterMname) = readName(packet, rdataStart)
                val (rname, afterRname) = readName(packet, afterMname)
                if (afterRname + 20 > rdataEnd) {
                    throw dnsError("Truncated SOA timers in DNS RDATA")
                }
                KNodeDnsSoaRecordData(
                    mname = mname,
                    rname = rname,
                    serial = readUInt32(packet, afterRname),
                    refresh = readInt32(packet, afterRname + 4),
                    retry = readInt32(packet, afterRname + 8),
                    expire = readInt32(packet, afterRname + 12),
                    minimum = readUInt32(packet, afterRname + 16)
                )
            }
            KNodeDnsRecordType.CAA -> {
                if (rdLength < 2) throw dnsError("Truncated CAA RDATA ($rdLength bytes)")
                val flags = packet[rdataStart].toInt() and 0xFF
                val tagLen = packet[rdataStart + 1].toInt() and 0xFF
                val tagStart = rdataStart + 2
                if (tagStart + tagLen > rdataEnd) {
                    throw dnsError("Truncated CAA tag in DNS RDATA")
                }
                val tag = packet.decodeToString(startIndex = tagStart, endIndex = tagStart + tagLen)
                val value = packet.decodeToString(startIndex = tagStart + tagLen, endIndex = rdataEnd)
                KNodeDnsCaaRecordData(flags, tag, value)
            }
            KNodeDnsRecordType.NAPTR -> {
                if (rdLength < 7) throw dnsError("Truncated NAPTR RDATA ($rdLength bytes)")
                val order = readUInt16(packet, rdataStart)
                val preference = readUInt16(packet, rdataStart + 2)
                val (flagsStr, p1) = readCharacterString(packet, rdataStart + 4, rdataEnd)
                val (servicesStr, p2) = readCharacterString(packet, p1, rdataEnd)
                val (regexpStr, p3) = readCharacterString(packet, p2, rdataEnd)
                val (replacement, _) = readName(packet, p3)
                KNodeDnsNaptrRecordData(order, preference, flagsStr, servicesStr, regexpStr, replacement)
            }
            KNodeDnsRecordType.OPT, KNodeDnsRecordType.ANY, KNodeDnsRecordType.UNKNOWN -> {
                KNodeDnsRawRecordData(packet.copyOfRange(rdataStart, rdataEnd))
            }
        }

        return KNodeDnsRecord(
            name = name,
            typeCode = typeCode,
            rclass = rclass,
            ttl = ttl,
            data = data
        ) to rdataEnd
    }

    private fun writeName(
        writer: WireWriter,
        name: String,
        compressionOffsets: MutableMap<String, Int>?
    ) {
        val clean = name.trim().trimEnd('.')
        if (clean.isEmpty()) {
            writer.writeByte(0)
            return
        }
        val labels = clean.split('.')
        for (i in labels.indices) {
            val suffix = labels.subList(i, labels.size).joinToString(".").lowercase()
            val ptrOffset = compressionOffsets?.get(suffix)
            if (ptrOffset != null && ptrOffset < 0x4000) {
                writer.writeUInt16(0xC000 or ptrOffset)
                return
            }
            if (compressionOffsets != null && writer.size < 0x4000) {
                compressionOffsets[suffix] = writer.size
            }
            val labelBytes = labels[i].encodeToByteArray()
            if (labelBytes.isEmpty() || labelBytes.size > 63) {
                throw dnsError("Invalid DNS label '${labels[i]}' (length=${labelBytes.size})")
            }
            writer.writeByte(labelBytes.size)
            writer.writeBytes(labelBytes)
        }
        writer.writeByte(0)
    }

    private fun readName(packet: ByteArray, startOffset: Int): Pair<String, Int> {
        val labels = ArrayList<String>()
        var pos = startOffset
        var returnOffset = -1
        var jumps = 0

        while (true) {
            if (pos >= packet.size) {
                throw dnsError("DNS domain name extends past packet boundary at $pos")
            }
            val len = packet[pos].toInt() and 0xFF
            when {
                len == 0 -> {
                    if (returnOffset < 0) returnOffset = pos + 1
                    break
                }
                (len and 0xC0) == 0xC0 -> {
                    if (pos + 1 >= packet.size) {
                        throw dnsError("Truncated DNS name compression pointer at $pos")
                    }
                    val target = ((len and 0x3F) shl 8) or (packet[pos + 1].toInt() and 0xFF)
                    if (target >= packet.size) {
                        throw dnsError("Out-of-bounds DNS compression pointer $target")
                    }
                    if (returnOffset < 0) {
                        returnOffset = pos + 2
                    }
                    jumps++
                    if (jumps > MAX_POINTER_JUMPS) {
                        throw dnsError("DNS compression pointer loop detected")
                    }
                    pos = target
                }
                (len and 0xC0) != 0 -> {
                    throw dnsError("Unsupported DNS label type bits: 0x${len.toString(16)}")
                }
                else -> {
                    pos++
                    if (pos + len > packet.size) {
                        throw dnsError("Truncated DNS label at $pos (len=$len)")
                    }
                    labels.add(packet.decodeToString(startIndex = pos, endIndex = pos + len))
                    pos += len
                }
            }
        }
        return (if (labels.isEmpty()) "." else labels.joinToString(".")) to returnOffset
    }

    private fun writeCharacterString(writer: WireWriter, text: String) {
        val bytes = text.encodeToByteArray()
        if (bytes.size > 255) {
            throw dnsError("DNS character-string exceeds 255 bytes: ${bytes.size}")
        }
        writer.writeByte(bytes.size)
        writer.writeBytes(bytes)
    }

    private fun readCharacterString(packet: ByteArray, offset: Int, limit: Int): Pair<String, Int> {
        if (offset >= limit) throw dnsError("Truncated DNS character-string length")
        val len = packet[offset].toInt() and 0xFF
        val start = offset + 1
        if (start + len > limit) throw dnsError("Truncated DNS character-string payload")
        return packet.decodeToString(startIndex = start, endIndex = start + len) to (start + len)
    }

    fun formatIpv4(bytes: ByteArray, offset: Int = 0): String {
        val b0 = bytes[offset].toInt() and 0xFF
        val b1 = bytes[offset + 1].toInt() and 0xFF
        val b2 = bytes[offset + 2].toInt() and 0xFF
        val b3 = bytes[offset + 3].toInt() and 0xFF
        return "$b0.$b1.$b2.$b3"
    }

    fun parseIpv4(address: String): ByteArray {
        val parts = address.trim().split('.')
        if (parts.size != 4) throw dnsError("Invalid IPv4 address: '$address'")
        return ByteArray(4) { i ->
            val v = parts[i].toIntOrNull()
                ?: throw dnsError("Invalid IPv4 octet '${parts[i]}' in '$address'")
            if (v !in 0..255) throw dnsError("Out-of-range IPv4 octet $v in '$address'")
            v.toByte()
        }
    }

    fun formatIpv6(bytes: ByteArray, offset: Int = 0): String {
        val groups = IntArray(8) { i ->
            ((bytes[offset + i * 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + i * 2 + 1].toInt() and 0xFF)
        }
        var bestStart = -1
        var bestLen = 0
        var curStart = -1
        var curLen = 0
        for (i in 0 until 8) {
            if (groups[i] == 0) {
                if (curStart < 0) curStart = i
                curLen++
                if (curLen > bestLen) {
                    bestStart = curStart
                    bestLen = curLen
                }
            } else {
                curStart = -1
                curLen = 0
            }
        }
        if (bestLen < 2) {
            bestStart = -1
            bestLen = 0
        }
        return buildString {
            var i = 0
            while (i < 8) {
                if (i == bestStart) {
                    append("::")
                    i += bestLen
                    continue
                }
                if (i > 0 && i != bestStart + bestLen) {
                    append(':')
                }
                append(groups[i].toString(16))
                i++
            }
        }
    }

    fun parseIpv6(address: String): ByteArray {
        val clean = address.trim().substringBefore('%')
        val doubleColonIdx = clean.indexOf("::")
        val leftGroups: List<String>
        val rightGroups: List<String>
        if (doubleColonIdx >= 0) {
            if (clean.indexOf("::", doubleColonIdx + 2) >= 0) {
                throw dnsError("Invalid IPv6 address (multiple '::'): '$address'")
            }
            val left = clean.substring(0, doubleColonIdx)
            val right = clean.substring(doubleColonIdx + 2)
            leftGroups = if (left.isEmpty()) emptyList() else left.split(':')
            rightGroups = if (right.isEmpty()) emptyList() else right.split(':')
            if (leftGroups.size + rightGroups.size > 7) {
                throw dnsError("Too many groups in compressed IPv6 address: '$address'")
            }
        } else {
            leftGroups = clean.split(':')
            rightGroups = emptyList()
            if (leftGroups.size != 8) {
                throw dnsError("Invalid IPv6 address group count: '$address'")
            }
        }

        val groups = IntArray(8)
        for (i in leftGroups.indices) {
            groups[i] = parseHex16(leftGroups[i], address)
        }
        val rightStart = 8 - rightGroups.size
        for (i in rightGroups.indices) {
            groups[rightStart + i] = parseHex16(rightGroups[i], address)
        }
        val out = ByteArray(16)
        for (i in 0 until 8) {
            out[i * 2] = ((groups[i] ushr 8) and 0xFF).toByte()
            out[i * 2 + 1] = (groups[i] and 0xFF).toByte()
        }
        return out
    }

    private fun parseHex16(token: String, fullAddr: String): Int {
        if (token.isEmpty() || token.length > 4) {
            throw dnsError("Invalid IPv6 hex group '$token' in '$fullAddr'")
        }
        return token.toIntOrNull(16)
            ?: throw dnsError("Invalid IPv6 hex group '$token' in '$fullAddr'")
    }

    private fun readUInt16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    private fun readInt32(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 24) or
            ((data[offset + 1].toInt() and 0xFF) shl 16) or
            ((data[offset + 2].toInt() and 0xFF) shl 8) or
            (data[offset + 3].toInt() and 0xFF)

    private fun readUInt32(data: ByteArray, offset: Int): Long =
        readInt32(data, offset).toLong() and 0xFFFF_FFFFL

    private fun dnsError(message: String): KNodeException =
        KNodeException(message, code = "ERR_DNS_WIRE_FORMAT")

    private class WireWriter(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity)
        var size: Int = 0
            private set

        fun writeByte(v: Int) {
            ensure(1)
            buf[size++] = (v and 0xFF).toByte()
        }

        fun writeUInt16(v: Int) {
            ensure(2)
            buf[size++] = ((v ushr 8) and 0xFF).toByte()
            buf[size++] = (v and 0xFF).toByte()
        }

        fun writeUInt32(v: Long) {
            ensure(4)
            buf[size++] = ((v ushr 24) and 0xFFL).toByte()
            buf[size++] = ((v ushr 16) and 0xFFL).toByte()
            buf[size++] = ((v ushr 8) and 0xFFL).toByte()
            buf[size++] = (v and 0xFFL).toByte()
        }

        fun writeBytes(bytes: ByteArray) {
            if (bytes.isEmpty()) return
            ensure(bytes.size)
            bytes.copyInto(buf, destinationOffset = size)
            size += bytes.size
        }

        fun patchUInt16(offset: Int, v: Int) {
            buf[offset] = ((v ushr 8) and 0xFF).toByte()
            buf[offset + 1] = (v and 0xFF).toByte()
        }

        private fun ensure(extra: Int) {
            if (size + extra <= buf.size) return
            var next = maxOf(buf.size, 64)
            while (next < size + extra) next *= 2
            buf = buf.copyOf(next)
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
