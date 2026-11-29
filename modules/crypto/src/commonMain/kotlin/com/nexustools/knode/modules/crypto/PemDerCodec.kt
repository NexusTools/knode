package com.nexustools.knode.modules.crypto

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeException

/**
 * Pure Kotlin PEM armor, ASN.1 DER TLV encoder/decoder, and RSA/ECDSA key blob conversion utilities.
 */
internal object PemDerCodec {
    data class PemBlock(val label: String, val der: ByteArray)
    data class DerElement(val tag: Int, val valueStart: Int, val valueLength: Int, val nextOffset: Int)

    private val RSA_OID = byteArrayOf(
        0x06, 0x09, 0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01,
        0x05, 0x00 // NULL
    )
    private val EC_PUBLIC_KEY_OID = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x02, 0x01)
    private val OID_SECP256R1 = byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0xCE.toByte(), 0x3D, 0x03, 0x01, 0x07)
    private val OID_SECP384R1 = byteArrayOf(0x2B, 0x81.toByte(), 0x04, 0x00, 0x22)
    private val OID_SECP521R1 = byteArrayOf(0x2B, 0x81.toByte(), 0x04, 0x00, 0x23)

    fun parsePem(pem: String): PemBlock {
        val lines = pem.replace("\r\n", "\n").replace("\r", "\n").lineSequence().toList()
        var label: String? = null
        val b64 = StringBuilder()
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("-----BEGIN ") && line.endsWith("-----")) {
                label = line.substring(11, line.length - 5).trim()
            } else if (line.startsWith("-----END ")) {
                break
            } else if (label != null && line.isNotEmpty()) {
                b64.append(line)
            }
        }
        val resolvedLabel = label ?: throw KNodeException("Invalid PEM block header", code = "ERR_CRYPTO_INVALID_KEY")
        val der = KNodeBuffer.from(b64.toString(), KNodeBufferEncoding.BASE64).toByteArray()
        return PemBlock(resolvedLabel, der)
    }

    fun formatPem(label: String, der: ByteArray): String {
        val b64 = KNodeBuffer.from(der).toString(KNodeBufferEncoding.BASE64)
        val sb = StringBuilder()
        sb.append("-----BEGIN ").append(label).append("-----\n")
        var i = 0
        while (i < b64.length) {
            val end = minOf(i + 64, b64.length)
            sb.append(b64, i, end).append('\n')
            i = end
        }
        sb.append("-----END ").append(label).append("-----")
        return sb.toString()
    }

    fun wrapPkcs1PrivateToPkcs8(pkcs1Der: ByteArray): ByteArray {
        val version = derInt(byteArrayOf(0))
        val algSeq = derSequence(RSA_OID)
        val octet = derOctetString(pkcs1Der)
        return derSequence(version + algSeq + octet)
    }

    fun buildRsaSpkiDer(modulusBe: ByteArray, exponentBe: ByteArray): ByteArray {
        val rsaPubSeq = derSequence(derIntUnsigned(modulusBe) + derIntUnsigned(exponentBe))
        val algSeq = derSequence(RSA_OID)
        val bitStr = derBitString(rsaPubSeq)
        return derSequence(algSeq + bitStr)
    }

    fun buildRsaPkcs8Der(
        modulusBe: ByteArray,
        exponentBe: ByteArray,
        pBe: ByteArray,
        qBe: ByteArray,
        dBe: ByteArray,
        dpBe: ByteArray,
        dqBe: ByteArray,
        qInvBe: ByteArray
    ): ByteArray {
        val pkcs1 = derSequence(
            derInt(byteArrayOf(0)) +
                derIntUnsigned(modulusBe) +
                derIntUnsigned(exponentBe) +
                derIntUnsigned(dBe) +
                derIntUnsigned(pBe) +
                derIntUnsigned(qBe) +
                derIntUnsigned(dpBe) +
                derIntUnsigned(dqBe) +
                derIntUnsigned(qInvBe)
        )
        return wrapPkcs1PrivateToPkcs8(pkcs1)
    }

    data class RsaKeyComponents(
        val modulusBe: ByteArray,
        val exponentBe: ByteArray,
        val pBe: ByteArray? = null,
        val qBe: ByteArray? = null
    )

    fun extractRsaPublicComponents(pem: String): RsaKeyComponents {
        val block = parsePem(pem)
        return when (block.label) {
            "RSA PUBLIC KEY" -> parseRsaPublicSeq(block.der)
            "PUBLIC KEY" -> {
                val outer = readElement(block.der, 0)
                val alg = readElement(block.der, outer.valueStart)
                val bitStr = readElement(block.der, alg.nextOffset)
                // skip unused bits byte at bitStr.valueStart
                val inner = block.der.copyOfRange(bitStr.valueStart + 1, bitStr.nextOffset)
                parseRsaPublicSeq(inner)
            }
            "PRIVATE KEY", "RSA PRIVATE KEY" -> {
                val pkcs1 = unwrapPrivatePkcs1(block)
                val seq = readElement(pkcs1, 0)
                val ver = readElement(pkcs1, seq.valueStart)
                val nEl = readElement(pkcs1, ver.nextOffset)
                val eEl = readElement(pkcs1, nEl.nextOffset)
                RsaKeyComponents(
                    stripLeadingZero(pkcs1.copyOfRange(nEl.valueStart, nEl.nextOffset)),
                    stripLeadingZero(pkcs1.copyOfRange(eEl.valueStart, eEl.nextOffset))
                )
            }
            else -> throw KNodeException("Unsupported RSA PEM label '${block.label}'", code = "ERR_CRYPTO_INVALID_KEY")
        }
    }

    fun extractRsaPrivateComponents(pem: String): RsaKeyComponents {
        val block = parsePem(pem)
        val pkcs1 = unwrapPrivatePkcs1(block)
        val seq = readElement(pkcs1, 0)
        val ver = readElement(pkcs1, seq.valueStart)
        val nEl = readElement(pkcs1, ver.nextOffset)
        val eEl = readElement(pkcs1, nEl.nextOffset)
        val dEl = readElement(pkcs1, eEl.nextOffset)
        val pEl = readElement(pkcs1, dEl.nextOffset)
        val qEl = readElement(pkcs1, pEl.nextOffset)
        return RsaKeyComponents(
            modulusBe = stripLeadingZero(pkcs1.copyOfRange(nEl.valueStart, nEl.nextOffset)),
            exponentBe = stripLeadingZero(pkcs1.copyOfRange(eEl.valueStart, eEl.nextOffset)),
            pBe = stripLeadingZero(pkcs1.copyOfRange(pEl.valueStart, pEl.nextOffset)),
            qBe = stripLeadingZero(pkcs1.copyOfRange(qEl.valueStart, qEl.nextOffset))
        )
    }

    private fun unwrapPrivatePkcs1(block: PemBlock): ByteArray {
        if (block.label == "RSA PRIVATE KEY") return block.der
        if (block.label == "PRIVATE KEY") {
            val outer = readElement(block.der, 0)
            val ver = readElement(block.der, outer.valueStart)
            val alg = readElement(block.der, ver.nextOffset)
            val oct = readElement(block.der, alg.nextOffset)
            return block.der.copyOfRange(oct.valueStart, oct.nextOffset)
        }
        throw KNodeException("Unsupported RSA private PEM label '${block.label}'", code = "ERR_CRYPTO_INVALID_KEY")
    }

    private fun parseRsaPublicSeq(der: ByteArray): RsaKeyComponents {
        val seq = readElement(der, 0)
        val nEl = readElement(der, seq.valueStart)
        val eEl = readElement(der, nEl.nextOffset)
        return RsaKeyComponents(
            modulusBe = stripLeadingZero(der.copyOfRange(nEl.valueStart, nEl.nextOffset)),
            exponentBe = stripLeadingZero(der.copyOfRange(eEl.valueStart, eEl.nextOffset))
        )
    }

    data class EcKeyComponents(
        val curveName: String,
        val coordSize: Int,
        val xBe: ByteArray,
        val yBe: ByteArray,
        val dBe: ByteArray? = null
    )

    fun curveOidBytes(curve: String): ByteArray = when (normalizeCurveName(curve)) {
        "secp256r1" -> OID_SECP256R1
        "secp384r1" -> OID_SECP384R1
        "secp521r1" -> OID_SECP521R1
        else -> throw KNodeException("Unsupported EC curve '$curve'", code = "ERR_CRYPTO_INVALID_CURVE")
    }

    fun normalizeCurveName(curve: String): String = when (curve.trim().lowercase()) {
        "p-256", "p256", "prime256v1", "secp256r1" -> "secp256r1"
        "p-384", "p384", "secp384r1" -> "secp384r1"
        "p-521", "p521", "secp521r1" -> "secp521r1"
        else -> throw KNodeException("Unsupported EC curve '$curve'", code = "ERR_CRYPTO_INVALID_CURVE")
    }

    fun curveCoordSize(curve: String): Int = when (normalizeCurveName(curve)) {
        "secp256r1" -> 32
        "secp384r1" -> 48
        "secp521r1" -> 66
        else -> 32
    }

    fun buildEcSpkiDer(curve: String, xBe: ByteArray, yBe: ByteArray): ByteArray {
        val coordLen = curveCoordSize(curve)
        val alg = derSequence(derTlv(0x06, EC_PUBLIC_KEY_OID) + derTlv(0x06, curveOidBytes(curve)))
        val uncomp = byteArrayOf(0x04) + padLeft(xBe, coordLen) + padLeft(yBe, coordLen)
        return derSequence(alg + derBitString(uncomp))
    }

    fun buildEcPkcs8Der(curve: String, xBe: ByteArray, yBe: ByteArray, dBe: ByteArray): ByteArray {
        val coordLen = curveCoordSize(curve)
        val uncomp = byteArrayOf(0x04) + padLeft(xBe, coordLen) + padLeft(yBe, coordLen)
        val ecPriv = derSequence(
            derInt(byteArrayOf(1)) +
                derOctetString(padLeft(dBe, coordLen)) +
                derTlv(0xA1, derBitString(uncomp))
        )
        val alg = derSequence(derTlv(0x06, EC_PUBLIC_KEY_OID) + derTlv(0x06, curveOidBytes(curve)))
        return derSequence(derInt(byteArrayOf(0)) + alg + derOctetString(ecPriv))
    }

    fun extractEcComponents(pem: String): EcKeyComponents {
        val block = parsePem(pem)
        when (block.label) {
            "PUBLIC KEY" -> {
                val outer = readElement(block.der, 0)
                val alg = readElement(block.der, outer.valueStart)
                val oid1 = readElement(block.der, alg.valueStart)
                val oid2 = readElement(block.der, oid1.nextOffset)
                val curve = identifyCurveOid(block.der.copyOfRange(oid2.valueStart, oid2.nextOffset))
                val coordSize = curveCoordSize(curve)
                val bitStr = readElement(block.der, alg.nextOffset)
                val point = block.der.copyOfRange(bitStr.valueStart + 1, bitStr.nextOffset)
                if (point.isEmpty() || point[0].toInt() != 0x04 || point.size != 1 + coordSize * 2) {
                    throw KNodeException("Invalid uncompressed EC point encoding", code = "ERR_CRYPTO_INVALID_KEY")
                }
                return EcKeyComponents(
                    curveName = curve,
                    coordSize = coordSize,
                    xBe = point.copyOfRange(1, 1 + coordSize),
                    yBe = point.copyOfRange(1 + coordSize, 1 + coordSize * 2)
                )
            }
            "PRIVATE KEY" -> {
                val outer = readElement(block.der, 0)
                val ver = readElement(block.der, outer.valueStart)
                val alg = readElement(block.der, ver.nextOffset)
                val oid1 = readElement(block.der, alg.valueStart)
                val oid2 = readElement(block.der, oid1.nextOffset)
                val curve = identifyCurveOid(block.der.copyOfRange(oid2.valueStart, oid2.nextOffset))
                val coordSize = curveCoordSize(curve)
                val privOctet = readElement(block.der, alg.nextOffset)
                val innerDer = block.der.copyOfRange(privOctet.valueStart, privOctet.nextOffset)
                val innerSeq = readElement(innerDer, 0)
                val innerVer = readElement(innerDer, innerSeq.valueStart)
                val dEl = readElement(innerDer, innerVer.nextOffset)
                val dBytes = padLeft(innerDer.copyOfRange(dEl.valueStart, dEl.nextOffset), coordSize)
                var xBytes = ByteArray(coordSize)
                var yBytes = ByteArray(coordSize)
                var offset = dEl.nextOffset
                while (offset < innerSeq.nextOffset) {
                    val field = readElement(innerDer, offset)
                    if (field.tag == 0xA1) {
                        val bs = readElement(innerDer, field.valueStart)
                        val pt = innerDer.copyOfRange(bs.valueStart + 1, bs.nextOffset)
                        if (pt.size == 1 + coordSize * 2 && pt[0].toInt() == 0x04) {
                            xBytes = pt.copyOfRange(1, 1 + coordSize)
                            yBytes = pt.copyOfRange(1 + coordSize, 1 + coordSize * 2)
                        }
                    }
                    offset = field.nextOffset
                }
                return EcKeyComponents(curve, coordSize, xBytes, yBytes, dBytes)
            }
            else -> throw KNodeException("Unsupported EC PEM label '${block.label}'", code = "ERR_CRYPTO_INVALID_KEY")
        }
    }

    fun ecdsaP1363ToDer(sig: ByteArray): ByteArray {
        val half = sig.size / 2
        val r = sig.copyOfRange(0, half)
        val s = sig.copyOfRange(half, sig.size)
        return derSequence(derIntUnsigned(r) + derIntUnsigned(s))
    }

    fun ecdsaDerToP1363(der: ByteArray, coordSize: Int): ByteArray {
        val seq = readElement(der, 0)
        val rEl = readElement(der, seq.valueStart)
        val sEl = readElement(der, rEl.nextOffset)
        val r = padLeft(stripLeadingZero(der.copyOfRange(rEl.valueStart, rEl.nextOffset)), coordSize)
        val s = padLeft(stripLeadingZero(der.copyOfRange(sEl.valueStart, sEl.nextOffset)), coordSize)
        return r + s
    }

    fun isRsaPem(pem: String): Boolean {
        val block = parsePem(pem)
        return when (block.label) {
            "RSA PRIVATE KEY", "RSA PUBLIC KEY" -> true
            "PRIVATE KEY" -> {
                val outer = readElement(block.der, 0)
                val ver = readElement(block.der, outer.valueStart)
                val alg = readElement(block.der, ver.nextOffset)
                val oid = readElement(block.der, alg.valueStart)
                val oidBytes = block.der.copyOfRange(oid.valueStart, oid.nextOffset)
                oidBytes.contentEquals(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01))
            }
            "PUBLIC KEY" -> {
                val outer = readElement(block.der, 0)
                val alg = readElement(block.der, outer.valueStart)
                val oid = readElement(block.der, alg.valueStart)
                val oidBytes = block.der.copyOfRange(oid.valueStart, oid.nextOffset)
                oidBytes.contentEquals(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x01))
            }
            else -> false
        }
    }

    private fun identifyCurveOid(oidBytes: ByteArray): String = when {
        oidBytes.contentEquals(OID_SECP256R1) -> "secp256r1"
        oidBytes.contentEquals(OID_SECP384R1) -> "secp384r1"
        oidBytes.contentEquals(OID_SECP521R1) -> "secp521r1"
        else -> throw KNodeException("Unsupported EC curve OID", code = "ERR_CRYPTO_INVALID_CURVE")
    }

    private fun readElement(data: ByteArray, offset: Int): DerElement {
        if (offset >= data.size) throw KNodeException("Truncated DER structure", code = "ERR_CRYPTO_INVALID_KEY")
        val tag = data[offset].toInt() and 0xFF
        val lenByte = data[offset + 1].toInt() and 0xFF
        val valueStart: Int
        val valueLen: Int
        if (lenByte < 0x80) {
            valueLen = lenByte
            valueStart = offset + 2
        } else {
            val count = lenByte and 0x7F
            var acc = 0
            for (i in 0 until count) {
                acc = (acc shl 8) or (data[offset + 2 + i].toInt() and 0xFF)
            }
            valueLen = acc
            valueStart = offset + 2 + count
        }
        return DerElement(tag, valueStart, valueLen, valueStart + valueLen)
    }

    private fun derSequence(content: ByteArray): ByteArray = derTlv(0x30, content)

    private fun derOctetString(content: ByteArray): ByteArray = derTlv(0x04, content)

    private fun derBitString(content: ByteArray): ByteArray = derTlv(0x03, byteArrayOf(0x00) + content)

    private fun derInt(bytes: ByteArray): ByteArray = derTlv(0x02, bytes)

    private fun derIntUnsigned(bytes: ByteArray): ByteArray {
        val trimmed = stripLeadingZero(bytes)
        val prefixed = if (trimmed.isNotEmpty() && (trimmed[0].toInt() and 0x80) != 0) {
            byteArrayOf(0x00) + trimmed
        } else if (trimmed.isEmpty()) {
            byteArrayOf(0x00)
        } else {
            trimmed
        }
        return derTlv(0x02, prefixed)
    }

    private fun derTlv(tag: Int, value: ByteArray): ByteArray {
        val lenBytes = encodeDerLength(value.size)
        val out = ByteArray(1 + lenBytes.size + value.size)
        out[0] = tag.toByte()
        lenBytes.copyInto(out, 1)
        value.copyInto(out, 1 + lenBytes.size)
        return out
    }

    private fun encodeDerLength(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len <= 0xFF -> byteArrayOf(0x81.toByte(), len.toByte())
        len <= 0xFFFF -> byteArrayOf(0x82.toByte(), (len ushr 8).toByte(), len.toByte())
        else -> byteArrayOf(
            0x83.toByte(),
            (len ushr 16).toByte(),
            (len ushr 8).toByte(),
            len.toByte()
        )
    }

    private fun stripLeadingZero(bytes: ByteArray): ByteArray {
        var idx = 0
        while (idx < bytes.size - 1 && bytes[idx].toInt() == 0) {
            idx++
        }
        return if (idx == 0) bytes else bytes.copyOfRange(idx, bytes.size)
    }

    fun padLeft(bytes: ByteArray, size: Int): ByteArray {
        val clean = stripLeadingZero(bytes)
        if (clean.size == size) return clean
        if (clean.size > size) return clean.copyOfRange(clean.size - size, clean.size)
        val out = ByteArray(size)
        clean.copyInto(out, destinationOffset = size - clean.size)
        return out
    }
}
