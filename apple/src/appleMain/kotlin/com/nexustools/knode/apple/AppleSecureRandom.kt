@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.apple

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Security.SecRandomCopyBytes
import platform.Security.errSecSuccess
import platform.Security.kSecRandomDefault

/**
 * Cryptographically secure random byte generator backed by Apple Security framework `SecRandomCopyBytes`.
 */
object AppleSecureRandom {
    fun nextBytes(size: Int): ByteArray {
        if (size < 0) {
            throw KNodeException("AppleSecureRandom size must be >= 0, got $size", code = "ERR_OUT_OF_RANGE")
        }
        if (size == 0) return ByteArray(0)
        val out = ByteArray(size)
        fillBytes(out, 0, size)
        return out
    }

    fun fillBytes(destination: ByteArray, offset: Int = 0, length: Int = destination.size - offset) {
        if (offset < 0 || length < 0 || offset + length > destination.size) {
            throw KNodeException(
                "Invalid random fill range offset=$offset length=$length size=${destination.size}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        if (length == 0) return
        val status = destination.usePinned { pinned ->
            SecRandomCopyBytes(kSecRandomDefault, length.toULong(), pinned.addressOf(offset))
        }
        if (status != errSecSuccess) {
            throw KNodeSystemException(
                code = "EIO",
                errno = status,
                syscall = "SecRandomCopyBytes",
                message = "SecRandomCopyBytes failed with OSStatus=$status"
            )
        }
    }
}
