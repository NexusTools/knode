@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.webauthn.linux

import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.posix.O_RDONLY
import platform.posix.RTLD_LAZY
import platform.posix.close
import platform.posix.closedir
import platform.posix.dlopen
import platform.posix.dlsym
import platform.posix.open
import platform.posix.opendir
import platform.posix.read
import platform.posix.readdir

/**
 * Native Linux (`linuxX64`, `linuxArm64`) [WebAuthnProvider] performing real `libfido2`
 * (`dlopen("libfido2.so.1")`) and `/sys/class/hidraw` / `/dev/hidraw*` CTAP2/U2F HID discovery.
 */
internal class LinuxWebAuthnProvider : WebAuthnProvider {
    override val backendId: String = "linux-libfido2-hidraw"

    private var fidoProbed: Boolean = false
    private var fidoHandle: COpaquePointer? = null
    private var fidoInitFn: CPointer<CFunction<(Int) -> Unit>>? = null
    private var fidoDevInfoNewFn: CPointer<CFunction<(ULong) -> COpaquePointer?>>? = null
    private var fidoDevInfoFreeFn: CPointer<CFunction<(COpaquePointer, ULong) -> Unit>>? = null
    private var fidoDevInfoManifestFn: CPointer<CFunction<(COpaquePointer, ULong, CPointer<ULongVar>) -> Int>>? = null

    private fun ensureFidoLoaded() {
        if (fidoProbed) return
        fidoProbed = true
        val handle = dlopen("libfido2.so.1", RTLD_LAZY) ?: dlopen("libfido2.so", RTLD_LAZY)
        fidoHandle = handle
        if (handle != null) {
            dlsym(handle, "fido_init")?.let { fidoInitFn = interpretCPointer(it.rawValue) }
            dlsym(handle, "fido_dev_info_new")?.let { fidoDevInfoNewFn = interpretCPointer(it.rawValue) }
            dlsym(handle, "fido_dev_info_free")?.let { fidoDevInfoFreeFn = interpretCPointer(it.rawValue) }
            dlsym(handle, "fido_dev_info_manifest")?.let { fidoDevInfoManifestFn = interpretCPointer(it.rawValue) }
            fidoInitFn?.invoke(0)
        }
    }

    override val isSupported: Boolean
        get() {
            ensureFidoLoaded()
            return fidoHandle != null || countFidoHidDevices() > 0
        }

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean {
        // Standard Linux desktops do not ship a built-in WebAuthn platform authenticator unless
        // a roaming/platform FIDO2 HID device is explicitly queried; report false honestly.
        return false
    }

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        val count = discoverFidoDeviceCount()
        if (count == 0) {
            val code = if (isSupported) {
                WebAuthnUnsupportedException.NOT_ALLOWED_ERROR
            } else {
                WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR
            }
            throw WebAuthnUnsupportedException(
                errorName = code,
                backendName = backendId,
                message = "No FIDO2/U2F HID authenticator device found on Linux ($backendId)."
            )
        }
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
            backendName = backendId,
            message = "Detected $count FIDO2 HID device(s), but user presence/PIN interaction is unavailable without UI prompt."
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        val count = discoverFidoDeviceCount()
        if (count == 0) {
            val code = if (isSupported) {
                WebAuthnUnsupportedException.NOT_ALLOWED_ERROR
            } else {
                WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR
            }
            throw WebAuthnUnsupportedException(
                errorName = code,
                backendName = backendId,
                message = "No FIDO2/U2F HID authenticator device found on Linux ($backendId)."
            )
        }
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
            backendName = backendId,
            message = "Detected $count FIDO2 HID device(s), but user presence/PIN assertion is unavailable without UI prompt."
        )
    }

    private fun discoverFidoDeviceCount(): Int {
        ensureFidoLoaded()
        val newFn = fidoDevInfoNewFn
        val manifestFn = fidoDevInfoManifestFn
        val freeFn = fidoDevInfoFreeFn
        if (newFn != null && manifestFn != null && freeFn != null) {
            val maxDevs = 16uL
            val devList = newFn.invoke(maxDevs)
            if (devList != null) {
                return try {
                    memScoped {
                        val ndevs = alloc<ULongVar>()
                        ndevs.value = 0uL
                        val rc = manifestFn.invoke(devList, maxDevs, ndevs.ptr)
                        if (rc == 0) ndevs.value.toInt() else countFidoHidDevices()
                    }
                } finally {
                    // fido_dev_info_free expects fido_dev_info_t**; pass pointer variable
                    memScoped {
                        val p = alloc<kotlinx.cinterop.COpaquePointerVar>()
                        p.value = devList
                        freeFn.invoke(p.ptr, maxDevs)
                    }
                }
            }
        }
        return countFidoHidDevices()
    }

    private fun countFidoHidDevices(): Int {
        val dir = opendir("/sys/class/hidraw") ?: return 0
        var count = 0
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKString()
                if (!name.startsWith("hidraw")) continue
                val descPath = "/sys/class/hidraw/$name/device/report_descriptor"
                val bytes = readSmallBytes(descPath) ?: continue
                if (hasFidoUsagePage(bytes)) {
                    count++
                }
            }
        } finally {
            closedir(dir)
        }
        return count
    }

    private fun readSmallBytes(path: String): ByteArray? {
        val fd = open(path, O_RDONLY)
        if (fd < 0) return null
        return try {
            memScoped {
                val buf = allocArray<ByteVar>(512)
                val n = read(fd, buf, 512uL).toInt()
                if (n <= 0) return null
                ByteArray(n) { i -> buf[i] }
            }
        } finally {
            close(fd)
        }
    }

    private fun hasFidoUsagePage(descriptor: ByteArray): Boolean {
        for (i in 0 until descriptor.size - 2) {
            if ((descriptor[i].toInt() and 0xFF) == 0x06 &&
                (descriptor[i + 1].toInt() and 0xFF) == 0xD0 &&
                (descriptor[i + 2].toInt() and 0xFF) == 0xF1
            ) {
                return true
            }
        }
        return false
    }
}
