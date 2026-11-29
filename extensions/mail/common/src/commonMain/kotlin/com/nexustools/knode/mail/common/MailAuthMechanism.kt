package com.nexustools.knode.mail.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * SASL authentication mechanisms shared across SMTP, IMAP, and POP3 (`PLAIN`, `LOGIN`,
 * `CRAM-MD5`, `XOAUTH2`, `APOP`, `EXTERNAL`) along with wire challenge/response helpers.
 */
enum class MailAuthMechanism(val saslName: String) {
    PLAIN("PLAIN"),
    LOGIN("LOGIN"),
    CRAM_MD5("CRAM-MD5"),
    XOAUTH2("XOAUTH2"),
    APOP("APOP"),
    EXTERNAL("EXTERNAL");

    companion object {
        fun fromSaslName(name: String): MailAuthMechanism? =
            entries.firstOrNull { it.saslName.equals(name.trim(), ignoreCase = true) }

        fun encodePlain(username: String, password: String, authzId: String = ""): String {
            val payload = "$authzId\u0000$username\u0000$password"
            return KNodeBuffer.from(payload, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
        }

        fun decodePlain(base64Payload: String): Triple<String, String, String> {
            val decoded = KNodeBuffer.from(base64Payload.trim(), KNodeBufferEncoding.BASE64)
                .toString(KNodeBufferEncoding.UTF8)
            val parts = decoded.split('\u0000')
            return when (parts.size) {
                3 -> Triple(parts[0], parts[1], parts[2])
                2 -> Triple("", parts[0], parts[1])
                else -> throw MailException("Malformed SASL PLAIN payload")
            }
        }

        fun encodeXOAuth2(username: String, accessToken: String): String {
            val raw = "user=$username\u0001auth=Bearer $accessToken\u0001\u0001"
            return KNodeBuffer.from(raw, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
        }

        fun decodeXOAuth2(base64Payload: String): Pair<String, String> {
            val raw = KNodeBuffer.from(base64Payload.trim(), KNodeBufferEncoding.BASE64)
                .toString(KNodeBufferEncoding.UTF8)
            val fields = raw.split('\u0001').filter { it.isNotEmpty() }
            var user = ""
            var token = ""
            for (field in fields) {
                if (field.startsWith("user=", ignoreCase = true)) {
                    user = field.substring(5)
                } else if (field.startsWith("auth=", ignoreCase = true)) {
                    val authVal = field.substring(5)
                    token = if (authVal.startsWith("Bearer ", ignoreCase = true)) {
                        authVal.substring(7)
                    } else {
                        authVal
                    }
                }
            }
            if (user.isEmpty()) throw MailException("Malformed SASL XOAUTH2 payload: missing user")
            return user to token
        }

        fun encodeCramMd5Response(username: String, password: String, challengeText: String): String {
            val digest = MailMd5Digest.hmacMd5(
                password.encodeToByteArray(),
                challengeText.encodeToByteArray()
            )
            val hex = MailMd5Digest.toHex(digest)
            val line = "$username $hex"
            return KNodeBuffer.from(line, KNodeBufferEncoding.UTF8).toString(KNodeBufferEncoding.BASE64)
        }

        fun verifyCramMd5Response(
            base64Response: String,
            challengeText: String,
            expectedPassword: String
        ): Pair<String, Boolean> {
            val decoded = KNodeBuffer.from(base64Response.trim(), KNodeBufferEncoding.BASE64)
                .toString(KNodeBufferEncoding.UTF8)
            val spaceIdx = decoded.lastIndexOf(' ')
            if (spaceIdx <= 0) throw MailException("Malformed CRAM-MD5 response")
            val username = decoded.substring(0, spaceIdx)
            val providedHex = decoded.substring(spaceIdx + 1).lowercase()
            return username to verifyCramMd5Digest(challengeText, providedHex, expectedPassword)
        }

        fun verifyCramMd5Digest(
            challengeText: String,
            providedHex: String,
            expectedPassword: String
        ): Boolean {
            val expectedHex = MailMd5Digest.toHex(
                MailMd5Digest.hmacMd5(expectedPassword.encodeToByteArray(), challengeText.encodeToByteArray())
            )
            return providedHex.lowercase() == expectedHex
        }

        fun computeApopDigest(bannerTimestamp: String, password: String): String {
            val raw = "$bannerTimestamp$password".encodeToByteArray()
            return MailMd5Digest.toHex(MailMd5Digest.md5(raw))
        }
    }
}
