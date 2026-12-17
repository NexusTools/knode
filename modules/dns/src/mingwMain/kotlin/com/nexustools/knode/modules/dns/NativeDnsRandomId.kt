@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.modules.dns

import com.nexustools.knode.desktop.windows.Win32DynamicLibraryLoader
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.invoke
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned

private const val BCRYPT_USE_SYSTEM_PREFERRED_RNG = 0x00000002u

private val bcryptLib by lazy { Win32DynamicLibraryLoader.openLibrary("bcrypt") }

private val fnBCryptGenRandom: CPointer<
    CFunction<(COpaquePointer?, COpaquePointer, UInt, UInt) -> Int>
> by lazy {
    Win32DynamicLibraryLoader.getProcAddress(bcryptLib, "BCryptGenRandom")!!.reinterpret()
}

internal actual fun randomDnsQueryId(): Int {
    val bytes = ByteArray(2)
    while (true) {
        val status = bytes.usePinned { pin ->
            fnBCryptGenRandom(null, pin.addressOf(0), 2u, BCRYPT_USE_SYSTEM_PREFERRED_RNG)
        }
        if (status != 0) {
            throw KNodeSystemException("EIO", status, "BCryptGenRandom", "BCryptGenRandom failed ($status)")
        }
        val id = ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
        if (id != 0) return id
    }
}
