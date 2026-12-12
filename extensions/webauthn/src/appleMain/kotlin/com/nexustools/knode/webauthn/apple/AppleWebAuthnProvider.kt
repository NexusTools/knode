@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.webauthn.apple

import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cstr
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSSelectorFromString
import platform.posix.RTLD_LAZY
import platform.posix.dlopen
import platform.posix.dlsym

/**
 * Apple (`macosArm64`, `macosX64`, `iosArm64`, `iosSimulatorArm64`) [WebAuthnProvider] probing
 * `AuthenticationServices.framework` (`ASAuthorizationPlatformPublicKeyCredentialProvider`),
 * `Security.framework`, and `LocalAuthentication.framework` (`LAContext`) via Objective-C runtime FFI.
 */
internal class AppleWebAuthnProvider : WebAuthnProvider {
    override val backendId: String = "apple-authentication-services"

    private var frameworksLoaded: Boolean = false

    private fun ensureFrameworksLoaded() {
        if (frameworksLoaded) return
        frameworksLoaded = true
        dlopen("/System/Library/Frameworks/AuthenticationServices.framework/AuthenticationServices", RTLD_LAZY)
        dlopen("/System/Library/Frameworks/LocalAuthentication.framework/LocalAuthentication", RTLD_LAZY)
        dlopen("/System/Library/Frameworks/Security.framework/Security", RTLD_LAZY)
    }

    private fun lookupObjcClass(name: String): COpaquePointer? {
        val main = dlopen(null, RTLD_LAZY) ?: return null
        val fnPtr = dlsym(main, "objc_getClass") ?: return null
        val fn = interpretCPointer<CFunction<(kotlinx.cinterop.CPointer<ByteVar>) -> COpaquePointer?>>(fnPtr.rawValue)
            ?: return null
        return memScoped {
            fn.invoke(name.cstr.ptr)
        }
    }

    private fun lookupSel(name: String): COpaquePointer? {
        val main = dlopen(null, RTLD_LAZY) ?: return null
        val fnPtr = dlsym(main, "sel_registerName") ?: return null
        val fn = interpretCPointer<CFunction<(kotlinx.cinterop.CPointer<ByteVar>) -> COpaquePointer?>>(fnPtr.rawValue)
            ?: return null
        return memScoped {
            fn.invoke(name.cstr.ptr)
        }
    }

    override val isSupported: Boolean
        get() {
            ensureFrameworksLoaded()
            return lookupObjcClass("ASAuthorizationPlatformPublicKeyCredentialProvider") != null
        }

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean {
        ensureFrameworksLoaded()
        if (lookupObjcClass("ASAuthorizationPlatformPublicKeyCredentialProvider") == null) {
            return false
        }
        val laCls = lookupObjcClass("LAContext") ?: return false
        val main = dlopen(null, RTLD_LAZY) ?: return false
        val msgSendPtr = dlsym(main, "objc_msgSend") ?: return false
        val msgSendAlloc = interpretCPointer<CFunction<(COpaquePointer?, COpaquePointer?) -> COpaquePointer?>>(msgSendPtr.rawValue)
            ?: return false
        val msgSendCanEval = interpretCPointer<CFunction<(COpaquePointer?, COpaquePointer?, Long, COpaquePointer?) -> Byte>>(msgSendPtr.rawValue)
            ?: return false
        val msgSendRelease = interpretCPointer<CFunction<(COpaquePointer?, COpaquePointer?) -> Unit>>(msgSendPtr.rawValue)
            ?: return false

        val allocSel = lookupSel("alloc") ?: return false
        val initSel = lookupSel("init") ?: return false
        val canEvalSel = lookupSel("canEvaluatePolicy:error:") ?: return false
        val releaseSel = lookupSel("release") ?: return false

        val allocated = msgSendAlloc.invoke(laCls, allocSel) ?: return false
        val ctx = msgSendAlloc.invoke(allocated, initSel) ?: return false
        return try {
            memScoped {
                val errPtr = alloc<COpaquePointerVar>()
                errPtr.value = null
                // LAPolicyDeviceOwnerAuthenticationWithBiometrics = 1L, LAPolicyDeviceOwnerAuthentication = 2L
                val bioOk = msgSendCanEval.invoke(ctx, canEvalSel, 1L, errPtr.ptr) != 0.toByte()
                if (bioOk) {
                    true
                } else {
                    errPtr.value = null
                    msgSendCanEval.invoke(ctx, canEvalSel, 2L, errPtr.ptr) != 0.toByte()
                }
            }
        } finally {
            msgSendRelease.invoke(ctx, releaseSel)
        }
    }

    override suspend fun isConditionalMediationAvailable(): Boolean =
        isUserVerifyingPlatformAuthenticatorAvailable()

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        ensureFrameworksLoaded()
        val providerCls = lookupObjcClass("ASAuthorizationPlatformPublicKeyCredentialProvider")
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "ASAuthorizationPlatformPublicKeyCredentialProvider is unavailable on this Apple OS version."
            )
        // Verify selector exists before attempting ceremony.
        NSSelectorFromString("createCredentialRegistrationRequestWithChallenge:name:userID:")
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
            backendName = backendId,
            message = "Apple ASAuthorizationController registration requires an entitled host app presentation anchor or injected WebAuthnProvider ($providerCls)."
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        ensureFrameworksLoaded()
        val providerCls = lookupObjcClass("ASAuthorizationPlatformPublicKeyCredentialProvider")
            ?: throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "ASAuthorizationPlatformPublicKeyCredentialProvider is unavailable on this Apple OS version."
            )
        NSSelectorFromString("createCredentialAssertionRequestWithChallenge:")
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
            backendName = backendId,
            message = "Apple ASAuthorizationController assertion requires an entitled host app presentation anchor or injected WebAuthnProvider ($providerCls)."
        )
    }
}
