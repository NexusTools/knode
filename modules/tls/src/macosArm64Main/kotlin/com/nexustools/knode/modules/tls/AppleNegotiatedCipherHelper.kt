@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.tls

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Security.SSLCipherSuiteVar
import platform.Security.SSLContextRef
import platform.Security.SSLGetNegotiatedCipher

internal actual fun appleReadNegotiatedCipherCode(ctx: SSLContextRef): Int? = memScoped {
    val cipherVar = alloc<SSLCipherSuiteVar>()
    if (SSLGetNegotiatedCipher(ctx, cipherVar.ptr) != 0) return null
    cipherVar.value.toInt()
}
