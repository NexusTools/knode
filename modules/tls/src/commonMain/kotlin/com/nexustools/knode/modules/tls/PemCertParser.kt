package com.nexustools.knode.modules.tls

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.model.KNodeTlsPeerCertificate
import com.nexustools.knode.modules.crypto.KNodeCrypto

internal object PemCertParser {
    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val B64_REV = IntArray(256) { -1 }.apply {
        for (i in B64_ALPHABET.indices) this[B64_ALPHABET[i].code] = i
    }

    fun extractPemBlocks(pemBytes: ByteArray, labelContains: String? = null): List<ByteArray> {
        val text = pemBytes.decodeToString()
        val blocks = mutableListOf<ByteArray>()
        var cursor = 0
        while (true) {
            val beginStart = text.indexOf("-----BEGIN ", cursor)
            if (beginStart < 0) break
            val headerEnd = text.indexOf("-----", beginStart + 11)
            if (headerEnd < 0) break
            val label = text.substring(beginStart + 11, headerEnd).trim()
            val endMarker = "-----END $label-----"
            val endPos = text.indexOf(endMarker, headerEnd + 5)
            if (endPos < 0) break
            if (labelContains == null || label.contains(labelContains, ignoreCase = true)) {
                val b64 = text.substring(headerEnd + 5, endPos)
                blocks.add(decodeBase64(b64))
            }
            cursor = endPos + endMarker.length
        }
        if (blocks.isEmpty() && pemBytes.isNotEmpty() && pemBytes[0] == 0x30.toByte()) {
            blocks.add(pemBytes)
        }
        return blocks
    }

    fun extractPrivateKeyDer(keyPemBytes: ByteArray): Pair<String, ByteArray>? {
        val text = keyPemBytes.decodeToString()
        val beginStart = text.indexOf("-----BEGIN ")
        if (beginStart < 0) {
            return if (keyPemBytes.isNotEmpty() && keyPemBytes[0] == 0x30.toByte()) {
                "PKCS8" to keyPemBytes
            } else {
                null
            }
        }
        val headerEnd = text.indexOf("-----", beginStart + 11)
        if (headerEnd < 0) return null
        val label = text.substring(beginStart + 11, headerEnd).trim()
        val endPos = text.indexOf("-----END $label-----", headerEnd + 5)
        if (endPos < 0) return null
        val der = decodeBase64(text.substring(headerEnd + 5, endPos))
        return when {
            label.equals("PRIVATE KEY", ignoreCase = true) -> "PKCS8" to der
            label.equals("RSA PRIVATE KEY", ignoreCase = true) -> "PKCS8" to wrapRsaPkcs1InPkcs8(der)
            label.equals("EC PRIVATE KEY", ignoreCase = true) -> "EC_SEC1" to der
            else -> label to der
        }
    }

    fun wrapRsaPkcs1InPkcs8(pkcs1: ByteArray): ByteArray {
        val algId = byteArrayOf(
            0x30, 0x0D,
            0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01,
            0x05, 0x00
        )
        val ver = byteArrayOf(0x02, 0x01, 0x00)
        val oct = encodeTlv(0x04, pkcs1)
        val inner = ver + algId + oct
        return encodeTlv(0x30, inner)
    }

    fun decodePeerCertificateDer(der: ByteArray, detailed: Boolean): KNodeTlsPeerCertificate {
        val fpBytes = KNodeCrypto.createHash("sha256").update(KNodeBuffer.wrap(der)).digest()
        val fpHex = buildString(fpBytes.length * 3) {
            for (i in 0 until fpBytes.length) {
                if (i > 0) append(':')
                val v = fpBytes[i].toInt() and 0xFF
                append(v.toString(16).uppercase().padStart(2, '0'))
            }
        }
        var serial = ""
        var issuer = emptyMap<String, String>()
        var subject = emptyMap<String, String>()
        var validFrom = ""
        var validTo = ""
        var san: String? = null

        val root = readTlv(der, 0)
        if (root != null && root.tag == 0x30) {
            val rootChildren = parseChildren(der, root.contentStart, root.contentEnd)
            val tbs = rootChildren.firstOrNull()
            if (tbs != null && tbs.tag == 0x30) {
                val fields = parseChildren(der, tbs.contentStart, tbs.contentEnd)
                var idx = 0
                if (idx < fields.size && fields[idx].tag == 0xA0) idx++ // optional version
                if (idx < fields.size && fields[idx].tag == 0x02) {
                    serial = bytesToHex(der, fields[idx].contentStart, fields[idx].contentEnd)
                    idx++
                }
                if (idx < fields.size) idx++ // signature alg
                if (idx < fields.size && fields[idx].tag == 0x30) {
                    issuer = parseName(der, fields[idx])
                    idx++
                }
                if (idx < fields.size && fields[idx].tag == 0x30) {
                    val times = parseChildren(der, fields[idx].contentStart, fields[idx].contentEnd)
                    if (times.size >= 2) {
                        validFrom = der.copyOfRange(times[0].contentStart, times[0].contentEnd).decodeToString()
                        validTo = der.copyOfRange(times[1].contentStart, times[1].contentEnd).decodeToString()
                    }
                    idx++
                }
                if (idx < fields.size && fields[idx].tag == 0x30) {
                    subject = parseName(der, fields[idx])
                    idx++
                }
                while (idx < fields.size) {
                    val f = fields[idx]
                    if (f.tag == 0xA3) {
                        san = parseSanFromExtensions(der, f.contentStart, f.contentEnd)
                    }
                    idx++
                }
            }
        }

        return KNodeTlsPeerCertificate(
            subject = subject,
            issuer = issuer,
            validFrom = validFrom,
            validTo = validTo,
            fingerprint256 = fpHex,
            serialNumber = serial,
            subjectAltName = san,
            raw = if (detailed) KNodeBuffer.wrap(der) else null
        )
    }

    private fun parseName(der: ByteArray, nameTlv: TlvNode): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (rdn in parseChildren(der, nameTlv.contentStart, nameTlv.contentEnd)) {
            for (attr in parseChildren(der, rdn.contentStart, rdn.contentEnd)) {
                val pair = parseChildren(der, attr.contentStart, attr.contentEnd)
                if (pair.size >= 2 && pair[0].tag == 0x06) {
                    val oid = bytesToHex(der, pair[0].contentStart, pair[0].contentEnd)
                    val key = when (oid) {
                        "550403" -> "CN"
                        "55040A" -> "O"
                        "55040B" -> "OU"
                        "550406" -> "C"
                        "550408" -> "ST"
                        "550407" -> "L"
                        else -> oid
                    }
                    val value = der.copyOfRange(pair[1].contentStart, pair[1].contentEnd).decodeToString()
                    map[key] = value
                }
            }
        }
        return map
    }

    private fun parseSanFromExtensions(der: ByteArray, start: Int, end: Int): String? {
        val extSeq = parseChildren(der, start, end).firstOrNull() ?: return null
        for (ext in parseChildren(der, extSeq.contentStart, extSeq.contentEnd)) {
            val parts = parseChildren(der, ext.contentStart, ext.contentEnd)
            if (parts.size >= 2 && parts[0].tag == 0x06 &&
                bytesToHex(der, parts[0].contentStart, parts[0].contentEnd) == "551D11"
            ) {
                val octet = parts.last()
                val gnSeq = parseChildren(der, octet.contentStart, octet.contentEnd).firstOrNull() ?: continue
                val names = mutableListOf<String>()
                for (gn in parseChildren(der, gnSeq.contentStart, gnSeq.contentEnd)) {
                    when (gn.tag) {
                        0x82 -> names.add("DNS:${der.copyOfRange(gn.contentStart, gn.contentEnd).decodeToString()}")
                        0x87 -> {
                            val len = gn.contentEnd - gn.contentStart
                            if (len == 4) {
                                val ip = (0 until 4).joinToString(".") { (der[gn.contentStart + it].toInt() and 0xFF).toString() }
                                names.add("IP Address:$ip")
                            }
                        }
                    }
                }
                if (names.isNotEmpty()) return names.joinToString(", ")
            }
        }
        return null
    }

    private fun decodeBase64(input: String): ByteArray {
        val clean = input.filter { !it.isWhitespace() }
        val out = ArrayList<Byte>((clean.length * 3) / 4)
        var i = 0
        while (i + 3 < clean.length) {
            val c0 = B64_REV[clean[i].code and 0xFF]
            val c1 = B64_REV[clean[i + 1].code and 0xFF]
            val c2 = if (clean[i + 2] == '=') -1 else B64_REV[clean[i + 2].code and 0xFF]
            val c3 = if (clean[i + 3] == '=') -1 else B64_REV[clean[i + 3].code and 0xFF]
            if (c0 < 0 || c1 < 0) break
            out.add(((c0 shl 2) or (c1 ushr 4)).toByte())
            if (c2 >= 0) {
                out.add((((c1 and 0xF) shl 4) or (c2 ushr 2)).toByte())
                if (c3 >= 0) {
                    out.add((((c2 and 0x3) shl 6) or c3).toByte())
                }
            }
            i += 4
        }
        return out.toByteArray()
    }

    private fun encodeTlv(tag: Int, content: ByteArray): ByteArray {
        val len = content.size
        val lenBytes = when {
            len < 128 -> byteArrayOf(len.toByte())
            len < 256 -> byteArrayOf(0x81.toByte(), len.toByte())
            else -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        }
        val out = ByteArray(1 + lenBytes.size + len)
        out[0] = tag.toByte()
        lenBytes.copyInto(out, 1)
        content.copyInto(out, 1 + lenBytes.size)
        return out
    }

    private data class TlvNode(val tag: Int, val contentStart: Int, val contentEnd: Int, val nextOffset: Int)

    private fun readTlv(der: ByteArray, offset: Int): TlvNode? {
        if (offset >= der.size) return null
        val tag = der[offset].toInt() and 0xFF
        if (offset + 1 >= der.size) return null
        val lenByte = der[offset + 1].toInt() and 0xFF
        var pos = offset + 2
        val len = if ((lenByte and 0x80) == 0) {
            lenByte
        } else {
            val numBytes = lenByte and 0x7F
            if (numBytes == 0 || pos + numBytes > der.size) return null
            var acc = 0
            repeat(numBytes) {
                acc = (acc shl 8) or (der[pos++].toInt() and 0xFF)
            }
            acc
        }
        val end = (pos + len).coerceAtMost(der.size)
        return TlvNode(tag, pos, end, end)
    }

    private fun parseChildren(der: ByteArray, start: Int, end: Int): List<TlvNode> {
        val list = mutableListOf<TlvNode>()
        var pos = start
        while (pos < end) {
            val node = readTlv(der, pos) ?: break
            list.add(node)
            if (node.nextOffset <= pos) break
            pos = node.nextOffset
        }
        return list
    }

    private fun bytesToHex(data: ByteArray, start: Int, end: Int): String = buildString((end - start) * 2) {
        for (i in start until end) {
            val v = data[i].toInt() and 0xFF
            append(v.toString(16).uppercase().padStart(2, '0'))
        }
    }
}
