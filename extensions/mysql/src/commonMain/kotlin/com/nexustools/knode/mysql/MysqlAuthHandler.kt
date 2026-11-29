package com.nexustools.knode.mysql

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * MySQL authentication protocol engine supporting `mysql_native_password`,
 * `caching_sha2_password` (fast SHA-256 scramble, TLS cleartext, and pure-Kotlin
 * RSA-OAEP-SHA1 public-key fallback), `sha256_password`, and `mysql_clear_password`.
 */
object MysqlAuthHandler {

    fun computeInitialResponse(
        pluginName: String,
        password: String,
        scramble: ByteArray
    ): ByteArray = when (pluginName) {
        "mysql_native_password" -> computeNativePasswordScramble(password, scramble)
        "caching_sha2_password" -> computeCachingSha2Scramble(password, scramble)
        "mysql_clear_password" -> (password + "\u0000").encodeToByteArray()
        "sha256_password" -> (password + "\u0000").encodeToByteArray()
        else -> computeCachingSha2Scramble(password, scramble)
    }

    /**
     * Computes `SHA1(password) XOR SHA1(scramble20 || SHA1(SHA1(password)))` per `mysql_native_password`.
     */
    fun computeNativePasswordScramble(password: String, scramble: ByteArray): ByteArray {
        if (password.isEmpty()) return ByteArray(0)
        val nonce = if (scramble.size > 20) scramble.copyOfRange(0, 20) else scramble
        val pwdBytes = password.encodeToByteArray()
        val stage1 = sha1(pwdBytes)
        val stage2 = sha1(stage1)
        val combined = ByteArray(nonce.size + stage2.size)
        nonce.copyInto(combined, 0)
        stage2.copyInto(combined, nonce.size)
        val mixed = sha1(combined)
        return xorBytes(stage1, mixed)
    }

    /**
     * Computes `SHA256(password) XOR SHA256(SHA256(SHA256(password)) || scramble20)` per `caching_sha2_password`.
     */
    fun computeCachingSha2Scramble(password: String, scramble: ByteArray): ByteArray {
        if (password.isEmpty()) return ByteArray(0)
        val nonce = if (scramble.size > 20) scramble.copyOfRange(0, 20) else scramble
        val pwdBytes = password.encodeToByteArray()
        val digest1 = sha256(pwdBytes)
        val digest2 = sha256(digest1)
        val combined = ByteArray(digest2.size + nonce.size)
        digest2.copyInto(combined, 0)
        nonce.copyInto(combined, digest2.size)
        val digest3 = sha256(combined)
        return xorBytes(digest1, digest3)
    }

    /**
     * Encrypts `(password + NUL) XOR cyclic(scramble)` with RSAES-OAEP-SHA1 using the server's PEM public key.
     */
    fun encryptPasswordWithRsaPublicKey(
        password: String,
        scramble: ByteArray,
        publicKeyPem: String
    ): ByteArray {
        val nonce = if (scramble.size > 20) scramble.copyOfRange(0, 20) else scramble
        if (nonce.isEmpty()) throw MysqlException("Missing server scramble for MySQL RSA authentication")
        val pwdWithNull = (password + "\u0000").encodeToByteArray()
        val xored = ByteArray(pwdWithNull.size) { i ->
            (pwdWithNull[i].toInt() xor nonce[i % nonce.size].toInt()).toByte()
        }
        val (modulusBytes, exponentBytes) = parseRsaPublicKeyPem(publicKeyPem)
        return rsaOaepSha1Encrypt(xored, modulusBytes, exponentBytes)
    }

    /**
     * Parses either `PUBLIC KEY` (X.509 SubjectPublicKeyInfo) or `RSA PUBLIC KEY` (PKCS#1) PEM
     * into `(modulusBigEndian, exponentBigEndian)` unsigned byte arrays.
     */
    fun parseRsaPublicKeyPem(pem: String): Pair<ByteArray, ByteArray> {
        val normalized = pem.replace("\r\n", "\n")
        var label = ""
        val b64 = StringBuilder()
        var inside = false
        for (rawLine in normalized.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("-----BEGIN ") && line.endsWith("-----")) {
                label = line.substring(11, line.length - 5).trim()
                inside = true
                b64.clear()
            } else if (line.startsWith("-----END ") && inside) {
                break
            } else if (inside && line.isNotEmpty()) {
                b64.append(line)
            }
        }
        if (b64.isEmpty()) throw MysqlException("Invalid PEM RSA public key")
        val der = KNodeBuffer.from(b64.toString(), KNodeBufferEncoding.BASE64).toByteArray()
        val pkcs1Bytes = if (label == "RSA PUBLIC KEY") {
            der
        } else {
            val spkiSeq = readDerTlv(der, 0, 0x30)
            val algSeq = readDerTlv(der, spkiSeq.valueStart, 0x30)
            val bitString = readDerTlv(der, algSeq.nextPos, 0x03)
            if (bitString.valueStart >= bitString.nextPos) {
                throw MysqlException("Empty SPKI BIT STRING in RSA public key")
            }
            der.copyOfRange(bitString.valueStart + 1, bitString.nextPos)
        }
        val rsaSeq = readDerTlv(pkcs1Bytes, 0, 0x30)
        val nTlv = readDerTlv(pkcs1Bytes, rsaSeq.valueStart, 0x02)
        val eTlv = readDerTlv(pkcs1Bytes, nTlv.nextPos, 0x02)
        val modulus = stripLeadingZeroes(pkcs1Bytes.copyOfRange(nTlv.valueStart, nTlv.nextPos))
        val exponent = stripLeadingZeroes(pkcs1Bytes.copyOfRange(eTlv.valueStart, eTlv.nextPos))
        return modulus to exponent
    }

    /**
     * Pure-Kotlin RFC 8017 section 7.1.1 RSAES-OAEP-ENCRYPT with SHA-1 and MGF1-SHA1
     * (matching OpenSSL `RSA_PKCS1_OAEP_PADDING` used by MySQL).
     */
    fun rsaOaepSha1Encrypt(
        message: ByteArray,
        modulusBytes: ByteArray,
        exponentBytes: ByteArray
    ): ByteArray {
        val k = modulusBytes.size
        val hLen = 20
        val maxMsgLen = k - 2 * hLen - 2
        if (maxMsgLen < message.size) {
            throw MysqlException("RSA key too small ($k bytes) for password length ${message.size}")
        }
        val lHash = sha1(ByteArray(0))
        val psLen = k - message.size - 2 * hLen - 2
        val dbLen = k - hLen - 1
        val db = ByteArray(dbLen)
        lHash.copyInto(db, 0)
        db[hLen + psLen] = 0x01
        message.copyInto(db, hLen + psLen + 1)

        val seed = MysqlCryptoHelper.randomBytes(hLen)
        val dbMask = mgf1Sha1(seed, dbLen)
        val maskedDb = xorBytes(db, dbMask)
        val seedMask = mgf1Sha1(maskedDb, hLen)
        val maskedSeed = xorBytes(seed, seedMask)

        val em = ByteArray(k)
        em[0] = 0x00
        maskedSeed.copyInto(em, 1)
        maskedDb.copyInto(em, 1 + hLen)

        val mInt = BigUInt.fromBigEndianBytes(em)
        val eInt = BigUInt.fromBigEndianBytes(exponentBytes)
        val nInt = BigUInt.fromBigEndianBytes(modulusBytes)
        val cipherInt = mInt.modPow(eInt, nInt)
        return cipherInt.toFixedBigEndianBytes(k)
    }

    private fun mgf1Sha1(seed: ByteArray, length: Int): ByteArray {
        val out = ByteArray(length)
        val input = ByteArray(seed.size + 4)
        seed.copyInto(input, 0)
        var offset = 0
        var counter = 0
        while (offset < length) {
            input[seed.size] = ((counter ushr 24) and 0xFF).toByte()
            input[seed.size + 1] = ((counter ushr 16) and 0xFF).toByte()
            input[seed.size + 2] = ((counter ushr 8) and 0xFF).toByte()
            input[seed.size + 3] = (counter and 0xFF).toByte()
            val block = sha1(input)
            val copyLen = minOf(block.size, length - offset)
            block.copyInto(out, offset, 0, copyLen)
            offset += copyLen
            counter++
        }
        return out
    }

    private fun sha1(data: ByteArray): ByteArray =
        MysqlCryptoHelper.sha1(data)

    private fun sha256(data: ByteArray): ByteArray =
        MysqlCryptoHelper.sha256(data)

    private fun xorBytes(a: ByteArray, b: ByteArray): ByteArray {
        val len = minOf(a.size, b.size)
        return ByteArray(len) { i -> (a[i].toInt() xor b[i].toInt()).toByte() }
    }

    private data class DerTlv(val tag: Int, val valueStart: Int, val nextPos: Int)

    private fun readDerTlv(buf: ByteArray, offset: Int, expectedTag: Int): DerTlv {
        if (offset >= buf.size) throw MysqlException("Truncated ASN.1 DER object")
        val tag = buf[offset].toInt() and 0xFF
        if (tag != expectedTag) {
            throw MysqlException("Unexpected ASN.1 DER tag 0x${tag.toString(16)}, expected 0x${expectedTag.toString(16)}")
        }
        val firstLen = buf[offset + 1].toInt() and 0xFF
        var pos = offset + 2
        val len = if ((firstLen and 0x80) == 0) {
            firstLen
        } else {
            val octets = firstLen and 0x7F
            if (octets <= 0 || octets > 4 || pos + octets > buf.size) {
                throw MysqlException("Unsupported ASN.1 DER length encoding")
            }
            var acc = 0
            for (i in 0 until octets) {
                acc = (acc shl 8) or (buf[pos++].toInt() and 0xFF)
            }
            acc
        }
        if (pos + len > buf.size) throw MysqlException("Truncated ASN.1 DER value")
        return DerTlv(tag, pos, pos + len)
    }

    private fun stripLeadingZeroes(bytes: ByteArray): ByteArray {
        var idx = 0
        while (idx < bytes.size - 1 && bytes[idx] == 0.toByte()) idx++
        return if (idx == 0) bytes else bytes.copyOfRange(idx, bytes.size)
    }

    /**
     * Compact unsigned big integer using little-endian 16-bit limbs (`0..65535`) for
     * allocation-lean, cross-platform modular exponentiation.
     */
    private class BigUInt(val limbs: IntArray, val length: Int) {
        val isZero: Boolean get() = length == 0

        fun bitLength(): Int {
            if (length == 0) return 0
            val top = limbs[length - 1]
            return (length - 1) * 16 + (32 - top.countLeadingZeroBits())
        }

        fun bitAt(bitIndex: Int): Boolean {
            val limbIdx = bitIndex / 16
            if (limbIdx >= length) return false
            return ((limbs[limbIdx] ushr (bitIndex % 16)) and 1) != 0
        }

        fun compareTo(other: BigUInt): Int {
            if (length != other.length) return length.compareTo(other.length)
            for (i in length - 1 downTo 0) {
                if (limbs[i] != other.limbs[i]) return limbs[i].compareTo(other.limbs[i])
            }
            return 0
        }

        fun mulMod(other: BigUInt, modulus: BigUInt): BigUInt {
            if (isZero || other.isZero) return ZERO
            val prod = IntArray(length + other.length)
            for (i in 0 until length) {
                val ai = limbs[i].toLong()
                var carry = 0L
                for (j in 0 until other.length) {
                    val cur = prod[i + j].toLong() + ai * other.limbs[j].toLong() + carry
                    prod[i + j] = (cur and 0xFFFFL).toInt()
                    carry = cur ushr 16
                }
                if (carry != 0L) {
                    prod[i + other.length] = (prod[i + other.length].toLong() + carry).toInt()
                }
            }
            return trim(prod).mod(modulus)
        }

        fun mod(modulus: BigUInt): BigUInt {
            if (modulus.isZero) throw MysqlException("RSA modulus cannot be zero")
            if (compareTo(modulus) < 0) return this
            val totalBits = bitLength()
            val rem = IntArray(modulus.length + 1)
            var remLen = 0
            for (b in totalBits - 1 downTo 0) {
                var carry = if (bitAt(b)) 1 else 0
                for (i in 0 until remLen) {
                    val shifted = (rem[i] shl 1) or carry
                    rem[i] = shifted and 0xFFFF
                    carry = shifted ushr 16
                }
                if (carry != 0) {
                    rem[remLen++] = carry
                }
                while (remLen > 0 && rem[remLen - 1] == 0) remLen--
                if (compareArrays(rem, remLen, modulus.limbs, modulus.length) >= 0) {
                    var borrow = 0
                    for (i in 0 until remLen) {
                        val mLimb = if (i < modulus.length) modulus.limbs[i] else 0
                        val diff = rem[i] - mLimb - borrow
                        if (diff < 0) {
                            rem[i] = diff + 0x10000
                            borrow = 1
                        } else {
                            rem[i] = diff
                            borrow = 0
                        }
                    }
                    while (remLen > 0 && rem[remLen - 1] == 0) remLen--
                }
            }
            return BigUInt(rem, remLen)
        }

        fun modPow(exponent: BigUInt, modulus: BigUInt): BigUInt {
            var result = ONE
            var base = this.mod(modulus)
            val expBits = exponent.bitLength()
            for (i in 0 until expBits) {
                if (exponent.bitAt(i)) {
                    result = result.mulMod(base, modulus)
                }
                if (i + 1 < expBits) {
                    base = base.mulMod(base, modulus)
                }
            }
            return result
        }

        fun toFixedBigEndianBytes(targetLen: Int): ByteArray {
            val out = ByteArray(targetLen)
            for (limbIdx in 0 until length) {
                val v = limbs[limbIdx]
                val loPos = targetLen - 1 - limbIdx * 2
                if (loPos >= 0) out[loPos] = (v and 0xFF).toByte()
                val hiPos = loPos - 1
                if (hiPos >= 0) out[hiPos] = ((v ushr 8) and 0xFF).toByte()
            }
            return out
        }

        companion object {
            val ZERO = BigUInt(IntArray(0), 0)
            val ONE = BigUInt(intArrayOf(1), 1)

            fun fromBigEndianBytes(bytes: ByteArray): BigUInt {
                val numLimbs = (bytes.size + 1) / 2
                val limbs = IntArray(numLimbs)
                for (i in 0 until numLimbs) {
                    val loIdx = bytes.size - 1 - i * 2
                    val hiIdx = loIdx - 1
                    val lo = if (loIdx >= 0) bytes[loIdx].toInt() and 0xFF else 0
                    val hi = if (hiIdx >= 0) bytes[hiIdx].toInt() and 0xFF else 0
                    limbs[i] = lo or (hi shl 8)
                }
                return trim(limbs)
            }

            private fun trim(limbs: IntArray): BigUInt {
                var len = limbs.size
                while (len > 0 && limbs[len - 1] == 0) len--
                return BigUInt(limbs, len)
            }

            private fun compareArrays(a: IntArray, aLen: Int, b: IntArray, bLen: Int): Int {
                if (aLen != bLen) return aLen.compareTo(bLen)
                for (i in aLen - 1 downTo 0) {
                    if (a[i] != b[i]) return a[i].compareTo(b[i])
                }
                return 0
            }
        }
    }
}
