package com.nexustools.knode.modules.crypto

import com.nexustools.knode.exception.KNodeException

/**
 * Shared algorithm name normalization and symmetric cipher specification parser.
 */
internal object CryptoAlgorithmParser {
    data class CipherSpec(
        val canonicalName: String,
        val family: String, // "aes", "chacha20"
        val keyBytes: Int,
        val mode: String // "cbc", "ctr", "gcm", "ecb", "poly1305"
    )

    fun normalizeDigest(algorithm: String): String {
        return when (algorithm.trim().lowercase().replace("_", "-")) {
            "md5" -> "md5"
            "sha1", "sha-1" -> "sha1"
            "sha256", "sha-256", "rsa-sha256" -> "sha256"
            "sha384", "sha-384", "rsa-sha384" -> "sha384"
            "sha512", "sha-512", "rsa-sha512" -> "sha512"
            else -> throw KNodeException(
                "Digest method '$algorithm' not supported",
                code = "ERR_CRYPTO_HASH_UNKNOWN"
            )
        }
    }

    fun parseCipher(algorithm: String): CipherSpec {
        val norm = algorithm.trim().lowercase()
        return when (norm) {
            "aes-128-cbc" -> CipherSpec(norm, "aes", 16, "cbc")
            "aes-192-cbc" -> CipherSpec(norm, "aes", 24, "cbc")
            "aes-256-cbc" -> CipherSpec(norm, "aes", 32, "cbc")
            "aes-128-ctr" -> CipherSpec(norm, "aes", 16, "ctr")
            "aes-192-ctr" -> CipherSpec(norm, "aes", 24, "ctr")
            "aes-256-ctr" -> CipherSpec(norm, "aes", 32, "ctr")
            "aes-128-gcm" -> CipherSpec(norm, "aes", 16, "gcm")
            "aes-192-gcm" -> CipherSpec(norm, "aes", 24, "gcm")
            "aes-256-gcm" -> CipherSpec(norm, "aes", 32, "gcm")
            "aes-128-ecb" -> CipherSpec(norm, "aes", 16, "ecb")
            "aes-192-ecb" -> CipherSpec(norm, "aes", 24, "ecb")
            "aes-256-ecb" -> CipherSpec(norm, "aes", 32, "ecb")
            "chacha20-poly1305" -> CipherSpec(norm, "chacha20", 32, "poly1305")
            else -> throw KNodeException("Unknown cipher '$algorithm'", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
        }
    }

    fun digestBlockSize(algorithm: String): Int = when (normalizeDigest(algorithm)) {
        "md5", "sha1", "sha256" -> 64
        "sha384", "sha512" -> 128
        else -> 64
    }

    fun pkcs7Pad(input: ByteArray, blockSize: Int = 16): ByteArray {
        val padLen = blockSize - (input.size % blockSize)
        val out = ByteArray(input.size + padLen)
        input.copyInto(out)
        for (i in input.size until out.size) {
            out[i] = padLen.toByte()
        }
        return out
    }

    fun pkcs7Unpad(input: ByteArray, blockSize: Int = 16): ByteArray {
        if (input.isEmpty() || input.size % blockSize != 0) {
            throw KNodeException("Invalid padded cipher block length", code = "ERR_OSSL_BAD_DECRYPT")
        }
        val padLen = input[input.size - 1].toInt() and 0xFF
        if (padLen < 1 || padLen > blockSize || padLen > input.size) {
            throw KNodeException("Invalid PKCS#7 padding", code = "ERR_OSSL_BAD_DECRYPT")
        }
        for (i in input.size - padLen until input.size) {
            if ((input[i].toInt() and 0xFF) != padLen) {
                throw KNodeException("Invalid PKCS#7 padding byte", code = "ERR_OSSL_BAD_DECRYPT")
            }
        }
        return input.copyOf(input.size - padLen)
    }

    fun incrementCounterBe(counter: ByteArray) {
        for (i in counter.size - 1 downTo 0) {
            val next = (counter[i].toInt() and 0xFF) + 1
            counter[i] = next.toByte()
            if ((next and 0x100) == 0) break
        }
    }
}
