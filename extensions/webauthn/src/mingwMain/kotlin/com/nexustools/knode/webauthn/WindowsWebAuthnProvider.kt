@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.webauthn

import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import com.nexustools.knode.webauthn.WebAuthnAssertionResponse
import com.nexustools.knode.webauthn.WebAuthnAttestationResponse
import com.nexustools.knode.webauthn.WebAuthnBase64Url
import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnCredentialDescriptor
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException
import com.nexustools.knode.webauthn.internal.WebAuthnClientDataBuilder
import kotlinx.cinterop.AutofreeScope
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.NativePlacement
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.toKStringFromUtf16
import kotlinx.cinterop.value
import kotlinx.cinterop.wcstr
import platform.posix.memset
import platform.windows.FreeLibrary
import platform.windows.GetProcAddress
import platform.windows.HINSTANCE__
import platform.windows.HWND
import platform.windows.LoadLibraryA

/**
 * Windows (`mingwX64`) [WebAuthnProvider] dynamically loading `webauthn.dll` and invoking
 * `WebAuthNGetApiVersionNumber`, `WebAuthNIsUserVerifyingPlatformAuthenticatorAvailable`,
 * `WebAuthNAuthenticatorMakeCredential`, and `WebAuthNAuthenticatorGetAssertion`.
 */
internal class WindowsWebAuthnProvider : WebAuthnProvider {
    override val backendId: String = "windows-webauthn-dll"

    private val lock = KNodePlatformLock()
    private var initialized: Boolean = false
    private var webauthnModule: CPointer<HINSTANCE__>? = null
    private var user32Module: CPointer<HINSTANCE__>? = null
    private var getApiVersionFn: CPointer<CFunction<() -> UInt>>? = null
    private var isUvpaaFn: CPointer<CFunction<(CPointer<IntVar>) -> Int>>? = null
    private var makeCredentialFn: CPointer<CFunction<(HWND?, COpaquePointer, COpaquePointer, COpaquePointer, COpaquePointer, COpaquePointer, CPointer<COpaquePointerVar>) -> Int>>? = null
    private var getAssertionFn: CPointer<CFunction<(HWND?, COpaquePointer, COpaquePointer, COpaquePointer, CPointer<COpaquePointerVar>) -> Int>>? = null
    private var freeAttestationFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var freeAssertionFn: CPointer<CFunction<(COpaquePointer) -> Unit>>? = null
    private var getErrorNameFn: CPointer<CFunction<(Int) -> CPointer<UShortVar>?>>? = null
    private var getForegroundWindowFn: CPointer<CFunction<() -> HWND?>>? = null

    private fun ensureLoaded() = lock.withLock {
        if (initialized) return@withLock
        initialized = true
        val mod = LoadLibraryA("webauthn.dll")
        webauthnModule = mod
        if (mod != null) {
            GetProcAddress(mod, "WebAuthNGetApiVersionNumber")?.let {
                getApiVersionFn = interpretCPointer(it.rawValue)
            }
            GetProcAddress(mod, "WebAuthNIsUserVerifyingPlatformAuthenticatorAvailable")?.let {
                isUvpaaFn = interpretCPointer(it.rawValue)
            }
            GetProcAddress(mod, "WebAuthNAuthenticatorMakeCredential")?.let {
                makeCredentialFn = interpretCPointer(it.rawValue)
            }
            GetProcAddress(mod, "WebAuthNAuthenticatorGetAssertion")?.let {
                getAssertionFn = interpretCPointer(it.rawValue)
            }
            GetProcAddress(mod, "WebAuthNFreeCredentialAttestation")?.let {
                freeAttestationFn = interpretCPointer(it.rawValue)
            }
            GetProcAddress(mod, "WebAuthNFreeAssertion")?.let {
                freeAssertionFn = interpretCPointer(it.rawValue)
            }
            GetProcAddress(mod, "WebAuthNGetErrorName")?.let {
                getErrorNameFn = interpretCPointer(it.rawValue)
            }
        }
        LoadLibraryA("user32.dll")?.let { user32 ->
            user32Module = user32
            GetProcAddress(user32, "GetForegroundWindow")?.let {
                getForegroundWindowFn = interpretCPointer(it.rawValue)
            }
        }
    }

    override val isSupported: Boolean
        get() {
            ensureLoaded()
            val verFn = lock.withLock { getApiVersionFn } ?: return false
            return verFn.invoke() >= 1u
        }

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean {
        ensureLoaded()
        val fn = lock.withLock { isUvpaaFn } ?: return false
        return KNodeIoDispatcher.shared.run {
            memScoped {
                val outFlag = alloc<IntVar>()
                outFlag.value = 0
                val hr = fn.invoke(outFlag.ptr)
                hr == 0 && outFlag.value != 0
            }
        }
    }

    override suspend fun isConditionalMediationAvailable(): Boolean {
        ensureLoaded()
        val ver = lock.withLock { getApiVersionFn }?.invoke() ?: 0u
        return ver >= 4u && isUserVerifyingPlatformAuthenticatorAvailable()
    }

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        ensureLoaded()
        val (makeFn, fgFn, freeFn, errFn) = lock.withLock {
            listOf(makeCredentialFn, getForegroundWindowFn, freeAttestationFn, getErrorNameFn)
        }
        @Suppress("UNCHECKED_CAST")
        val typedMakeFn = makeFn as? CPointer<CFunction<(HWND?, COpaquePointer, COpaquePointer, COpaquePointer, COpaquePointer, COpaquePointer, CPointer<COpaquePointerVar>) -> Int>>
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "Windows webauthn.dll WebAuthNAuthenticatorMakeCredential is unavailable."
            )
        @Suppress("UNCHECKED_CAST")
        val typedFgFn = fgFn as? CPointer<CFunction<() -> HWND?>>
        @Suppress("UNCHECKED_CAST")
        val typedFreeFn = freeFn as? CPointer<CFunction<(COpaquePointer) -> Unit>>
        @Suppress("UNCHECKED_CAST")
        val typedErrFn = errFn as? CPointer<CFunction<(Int) -> CPointer<UShortVar>?>>
        val hwnd = typedFgFn?.invoke()
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
                backendName = backendId,
                message = "No foreground window handle is available for Windows Hello WebAuthn ceremony."
            )

        val clientDataBytes = WebAuthnClientDataBuilder.buildClientDataJson(
            type = "webauthn.create",
            challenge = options.challenge,
            origin = options.origin
        )

        return KNodeIoDispatcher.shared.run {
            memScoped {
                val rpIdPtr = (options.rp.id ?: "localhost").wcstr.getPointer(this)
                val rpNamePtr = options.rp.name.wcstr.getPointer(this)
                val rpBuf = allocZeroed(32)
                writeDword(rpBuf, 0, 1u)
                writePtr(rpBuf, 8, rpIdPtr.rawValue)
                writePtr(rpBuf, 16, rpNamePtr.rawValue)

                val userIdBuf = allocBytes(options.user.id)
                val userNamePtr = options.user.name.wcstr.getPointer(this)
                val userDisplayPtr = options.user.displayName.wcstr.getPointer(this)
                val userBuf = allocZeroed(40)
                writeDword(userBuf, 0, 1u)
                writeDword(userBuf, 4, options.user.id.size.toUInt())
                writePtr(userBuf, 8, userIdBuf.rawValue)
                writePtr(userBuf, 16, userNamePtr.rawValue)
                writePtr(userBuf, 32, userDisplayPtr.rawValue)

                val credTypeW = "public-key".wcstr.getPointer(this)
                val paramCount = options.pubKeyCredParams.size
                val paramStride = 24
                val paramArrBuf = allocZeroed(paramCount * paramStride)
                for (i in 0 until paramCount) {
                    val base = i * paramStride
                    writeDword(paramArrBuf, base, 1u)
                    writePtr(paramArrBuf, base + 8, credTypeW.rawValue)
                    writeDword(paramArrBuf, base + 16, options.pubKeyCredParams[i].alg.toUInt())
                }
                val paramsContainer = allocZeroed(16)
                writeDword(paramsContainer, 0, paramCount.toUInt())
                writePtr(paramsContainer, 8, paramArrBuf.rawValue)

                val clientDataNative = allocBytes(clientDataBytes)
                val hashAlgW = "SHA-256".wcstr.getPointer(this)
                val clientDataStruct = allocZeroed(24)
                writeDword(clientDataStruct, 0, 1u)
                writeDword(clientDataStruct, 4, clientDataBytes.size.toUInt())
                writePtr(clientDataStruct, 8, clientDataNative.rawValue)
                writePtr(clientDataStruct, 16, hashAlgW.rawValue)

                val excludeCredListPtr = allocCredentialList(options.excludeCredentials, credTypeW)

                val optsBuf = allocZeroed(128)
                writeDword(optsBuf, 0, 3u) // dwVersion = WEBAUTHN_AUTHENTICATOR_MAKE_CREDENTIAL_OPTIONS_VERSION_3
                writeDword(optsBuf, 4, (options.timeoutMs ?: 60_000L).coerceIn(1_000L, 600_000L).toUInt())
                val attachCode = when (options.authenticatorSelection?.authenticatorAttachment) {
                    "platform" -> 1u
                    "cross-platform" -> 2u
                    else -> 0u
                }
                writeDword(optsBuf, 40, attachCode)
                val requireRk = if (options.authenticatorSelection?.requireResidentKey == true ||
                    options.authenticatorSelection?.residentKey == "required"
                ) 1u else 0u
                writeDword(optsBuf, 44, requireRk)
                val uvCode = when (options.authenticatorSelection?.userVerification) {
                    "required" -> 1u
                    "preferred" -> 2u
                    "discouraged" -> 3u
                    else -> 0u
                }
                writeDword(optsBuf, 48, uvCode)
                val attCode = when (options.attestation) {
                    "none" -> 1u
                    "indirect" -> 2u
                    "direct" -> 3u
                    "enterprise" -> 4u
                    else -> 1u
                }
                writeDword(optsBuf, 52, attCode)
                if (excludeCredListPtr != null) {
                    writePtr(optsBuf, 72, excludeCredListPtr.rawValue)
                }

                val outAttestation = alloc<COpaquePointerVar>()
                outAttestation.value = null
                val hr = typedMakeFn.invoke(
                    hwnd,
                    rpBuf,
                    userBuf,
                    paramsContainer,
                    clientDataStruct,
                    optsBuf,
                    outAttestation.ptr
                )
                if (hr != 0 || outAttestation.value == null) {
                    throw mapHresult(hr, "WebAuthNAuthenticatorMakeCredential failed", typedErrFn)
                }
                val attPtr = outAttestation.value!!
                try {
                    val cbAuthData = readDword(attPtr, 16).toInt()
                    val pbAuthData = readPtr(attPtr, 24)
                    val cbAttObj = readDword(attPtr, 64).toInt()
                    val pbAttObj = readPtr(attPtr, 72)
                    val cbCredId = readDword(attPtr, 80).toInt()
                    val pbCredId = readPtr(attPtr, 88)
                    val usedTransport = readDword(attPtr, 112)

                    val credIdBytes = copyBytes(pbCredId, cbCredId)
                    val authDataBytes = copyBytes(pbAuthData, cbAuthData)
                    val attObjBytes = copyBytes(pbAttObj, cbAttObj)
                    val transports = decodeTransportFlags(usedTransport)
                    val attachment = deriveAttachmentFromTransport(usedTransport)
                        ?: options.authenticatorSelection?.authenticatorAttachment
                    val idB64 = WebAuthnBase64Url.encode(credIdBytes)

                    WebAuthnCredential(
                        id = idB64,
                        rawId = credIdBytes,
                        type = "public-key",
                        authenticatorAttachment = attachment,
                        response = WebAuthnAttestationResponse(
                            clientDataJSON = clientDataBytes,
                            attestationObject = attObjBytes,
                            transports = transports,
                            authenticatorData = authDataBytes.takeIf { it.isNotEmpty() }
                        )
                    )
                } finally {
                    typedFreeFn?.invoke(attPtr)
                }
            }
        }
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        ensureLoaded()
        val (getFn, fgFn, freeFn, errFn) = lock.withLock {
            listOf(getAssertionFn, getForegroundWindowFn, freeAssertionFn, getErrorNameFn)
        }
        @Suppress("UNCHECKED_CAST")
        val typedGetFn = getFn as? CPointer<CFunction<(HWND?, COpaquePointer, COpaquePointer, COpaquePointer, CPointer<COpaquePointerVar>) -> Int>>
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "Windows webauthn.dll WebAuthNAuthenticatorGetAssertion is unavailable."
            )
        @Suppress("UNCHECKED_CAST")
        val typedFgFn = fgFn as? CPointer<CFunction<() -> HWND?>>
        @Suppress("UNCHECKED_CAST")
        val typedFreeFn = freeFn as? CPointer<CFunction<(COpaquePointer) -> Unit>>
        @Suppress("UNCHECKED_CAST")
        val typedErrFn = errFn as? CPointer<CFunction<(Int) -> CPointer<UShortVar>?>>
        val hwnd = typedFgFn?.invoke()
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
                backendName = backendId,
                message = "No foreground window handle is available for Windows Hello WebAuthn ceremony."
            )

        val clientDataBytes = WebAuthnClientDataBuilder.buildClientDataJson(
            type = "webauthn.get",
            challenge = options.challenge,
            origin = options.origin
        )

        return KNodeIoDispatcher.shared.run {
            memScoped {
                val rpIdW = (options.rpId ?: "localhost").wcstr.getPointer(this)
                val clientDataNative = allocBytes(clientDataBytes)
                val hashAlgW = "SHA-256".wcstr.getPointer(this)
                val clientDataStruct = allocZeroed(24)
                writeDword(clientDataStruct, 0, 1u)
                writeDword(clientDataStruct, 4, clientDataBytes.size.toUInt())
                writePtr(clientDataStruct, 8, clientDataNative.rawValue)
                writePtr(clientDataStruct, 16, hashAlgW.rawValue)

                val credTypeW = "public-key".wcstr.getPointer(this)
                val allowCredListPtr = allocCredentialList(options.allowCredentials, credTypeW)

                val optsBuf = allocZeroed(112)
                writeDword(optsBuf, 0, 4u) // dwVersion = WEBAUTHN_AUTHENTICATOR_GET_ASSERTION_OPTIONS_VERSION_4
                writeDword(optsBuf, 4, (options.timeoutMs ?: 60_000L).coerceIn(1_000L, 600_000L).toUInt())
                val uvCode = when (options.userVerification) {
                    "required" -> 1u
                    "preferred" -> 2u
                    "discouraged" -> 3u
                    else -> 0u
                }
                writeDword(optsBuf, 44, uvCode)
                if (allowCredListPtr != null) {
                    writePtr(optsBuf, 80, allowCredListPtr.rawValue)
                }

                val outAssertion = alloc<COpaquePointerVar>()
                outAssertion.value = null
                val hr = typedGetFn.invoke(
                    hwnd,
                    rpIdW,
                    clientDataStruct,
                    optsBuf,
                    outAssertion.ptr
                )
                if (hr != 0 || outAssertion.value == null) {
                    throw mapHresult(hr, "WebAuthNAuthenticatorGetAssertion failed", typedErrFn)
                }
                val assPtr = outAssertion.value!!
                try {
                    val cbAuthData = readDword(assPtr, 4).toInt()
                    val pbAuthData = readPtr(assPtr, 8)
                    val cbSig = readDword(assPtr, 16).toInt()
                    val pbSig = readPtr(assPtr, 24)
                    val cbCredId = readDword(assPtr, 36).toInt()
                    val pbCredId = readPtr(assPtr, 40)
                    val pbUserId = readPtr(assPtr, 56)
                    val cbUserId = readDword(assPtr, 64).toInt()

                    val credIdBytes = copyBytes(pbCredId, cbCredId)
                    val authDataBytes = copyBytes(pbAuthData, cbAuthData)
                    val sigBytes = copyBytes(pbSig, cbSig)
                    val userHandleBytes = copyBytes(pbUserId, cbUserId).takeIf { it.isNotEmpty() }

                    WebAuthnCredential(
                        id = WebAuthnBase64Url.encode(credIdBytes),
                        rawId = credIdBytes,
                        type = "public-key",
                        authenticatorAttachment = null,
                        response = WebAuthnAssertionResponse(
                            clientDataJSON = clientDataBytes,
                            authenticatorData = authDataBytes,
                            signature = sigBytes,
                            userHandle = userHandleBytes
                        )
                    )
                } finally {
                    typedFreeFn?.invoke(assPtr)
                }
            }
        }
    }

    override fun dispose() {
        val (mod1, mod2) = lock.withLock {
            val w = webauthnModule
            val u = user32Module
            webauthnModule = null
            user32Module = null
            initialized = false
            getApiVersionFn = null
            isUvpaaFn = null
            makeCredentialFn = null
            getAssertionFn = null
            freeAttestationFn = null
            freeAssertionFn = null
            getErrorNameFn = null
            getForegroundWindowFn = null
            w to u
        }
        mod1?.let { FreeLibrary(it) }
        mod2?.let { FreeLibrary(it) }
    }

    private fun AutofreeScope.allocCredentialList(
        descriptors: List<WebAuthnCredentialDescriptor>,
        defaultCredTypeW: CPointer<UShortVar>
    ): CPointer<ByteVar>? {
        if (descriptors.isEmpty()) return null
        val count = descriptors.size
        val ptrArray = allocArray<COpaquePointerVar>(count)
        for (i in 0 until count) {
            val desc = descriptors[i]
            val idNative = allocBytes(desc.id)
            val typeW = if (desc.type == "public-key") {
                defaultCredTypeW
            } else {
                desc.type.wcstr.getPointer(this)
            }
            val credEx = allocZeroed(32)
            writeDword(credEx, 0, 1u) // dwVersion = WEBAUTHN_CREDENTIAL_EX_CURRENT_VERSION
            writeDword(credEx, 4, desc.id.size.toUInt())
            writePtr(credEx, 8, idNative.rawValue)
            writePtr(credEx, 16, typeW.rawValue)
            writeDword(credEx, 24, encodeTransportFlags(desc.transports))
            ptrArray[i] = credEx
        }
        val listStruct = allocZeroed(16)
        writeDword(listStruct, 0, count.toUInt())
        writePtr(listStruct, 8, ptrArray.rawValue)
        return listStruct
    }

    private fun mapHresult(
        hr: Int,
        prefix: String,
        errNameFn: CPointer<CFunction<(Int) -> CPointer<UShortVar>?>>?
    ): WebAuthnUnsupportedException {
        val winErrName = errNameFn?.invoke(hr)?.toKStringFromUtf16()
        val mappedName = when (winErrName) {
            "NotAllowedError" -> WebAuthnUnsupportedException.NOT_ALLOWED_ERROR
            "InvalidStateError" -> WebAuthnUnsupportedException.INVALID_STATE_ERROR
            "NotSupportedError" -> WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR
            "SecurityError" -> WebAuthnUnsupportedException.SECURITY_ERROR
            "AbortError" -> WebAuthnUnsupportedException.ABORT_ERROR
            else -> when (hr.toUInt()) {
                0x80090036u, 0x800704C7u -> WebAuthnUnsupportedException.NOT_ALLOWED_ERROR
                0x80090029u -> WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR
                0x8009000Fu -> WebAuthnUnsupportedException.INVALID_STATE_ERROR
                else -> WebAuthnUnsupportedException.NOT_ALLOWED_ERROR
            }
        }
        val hex = hr.toUInt().toString(16).padStart(8, '0')
        val label = winErrName ?: "0x$hex"
        return WebAuthnUnsupportedException(
            errorName = mappedName,
            backendName = backendId,
            message = "$prefix ($label, HRESULT=0x$hex)."
        )
    }

    private fun encodeTransportFlags(transports: List<String>): UInt {
        var flags = 0u
        for (t in transports) {
            when (t.lowercase()) {
                "usb" -> flags = flags or 0x01u
                "nfc" -> flags = flags or 0x02u
                "ble" -> flags = flags or 0x04u
                "internal" -> flags = flags or 0x10u
            }
        }
        return flags
    }

    private fun decodeTransportFlags(flags: UInt): List<String> {
        val out = ArrayList<String>()
        if ((flags and 0x01u) != 0u) out.add("usb")
        if ((flags and 0x02u) != 0u) out.add("nfc")
        if ((flags and 0x04u) != 0u) out.add("ble")
        if ((flags and 0x10u) != 0u) out.add("internal")
        return out
    }

    private fun deriveAttachmentFromTransport(flags: UInt): String? = when {
        (flags and 0x10u) != 0u -> "platform"
        (flags and 0x07u) != 0u -> "cross-platform"
        else -> null
    }

    private fun NativePlacement.allocZeroed(size: Int): CPointer<ByteVar> {
        val buf = allocArray<ByteVar>(size)
        memset(buf, 0, size.toULong())
        return buf
    }

    private fun NativePlacement.allocBytes(bytes: ByteArray): CPointer<ByteVar> {
        val sz = bytes.size.coerceAtLeast(1)
        val buf = allocArray<ByteVar>(sz)
        for (i in bytes.indices) {
            buf[i] = bytes[i]
        }
        return buf
    }

    private fun writeDword(base: CPointer<ByteVar>, offset: Int, value: UInt) {
        val p = interpretCPointer<UIntVar>(base.rawValue + offset.toLong())!!
        p.pointed.value = value
    }

    private fun writePtr(base: CPointer<ByteVar>, offset: Int, value: kotlinx.cinterop.NativePtr) {
        val p = interpretCPointer<COpaquePointerVar>(base.rawValue + offset.toLong())!!
        p.pointed.value = interpretCPointer(value)
    }

    private fun readDword(base: COpaquePointer, offset: Int): UInt {
        val p = interpretCPointer<UIntVar>(base.rawValue + offset.toLong())!!
        return p.pointed.value
    }

    private fun readPtr(base: COpaquePointer, offset: Int): COpaquePointer? {
        val p = interpretCPointer<COpaquePointerVar>(base.rawValue + offset.toLong())!!
        return p.pointed.value
    }

    private fun copyBytes(ptr: COpaquePointer?, length: Int): ByteArray {
        if (ptr == null || length <= 0) return ByteArray(0)
        val out = ByteArray(length)
        val src = interpretCPointer<ByteVar>(ptr.rawValue) ?: return ByteArray(0)
        for (i in 0 until length) {
            out[i] = src[i]
        }
        return out
    }
}

internal actual fun createPlatformWebAuthnProvider(): WebAuthnProvider = WindowsWebAuthnProvider()
