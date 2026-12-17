package com.nexustools.knode.webauthn

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.nexustools.knode.mobile.android.KNodeAndroidRuntime
import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnExtension
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException

/**
 * Android (`androidMain`) [WebAuthnProvider] hooking into [KNodeAndroidRuntime],
 * optional [activeActivityProvider] hooks, `androidx.credentials.CredentialManager`,
 * Google Play Services `Fido`, and `BiometricManager`.
 */
internal class AndroidWebAuthnProvider(
    private val activeActivityProvider: (() -> Any?)? = null
) : WebAuthnProvider {
    override val backendId: String = "android-credential-manager"

    private fun resolveActiveActivity(): Any? =
        activeActivityProvider?.invoke() ?: WebAuthnExtension.activeActivityProvider?.invoke()

    private fun resolveContext(): Context? =
        KNodeAndroidRuntime.applicationContextOrNull()
            ?: (resolveActiveActivity() as? Context)

    private fun hasCredentialManager(): Boolean = try {
        Class.forName("androidx.credentials.CredentialManager")
        true
    } catch (_: ClassNotFoundException) {
        false
    } catch (_: LinkageError) {
        false
    }

    private fun hasPlayServicesFido(): Boolean = try {
        Class.forName("com.google.android.gms.fido.Fido")
        true
    } catch (_: ClassNotFoundException) {
        false
    } catch (_: LinkageError) {
        false
    }

    override val isSupported: Boolean = false

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean {
        val ctx = resolveContext() ?: return false
        if (Build.VERSION.SDK_INT < 28) return false
        if (!hasCredentialManager() && !hasPlayServicesFido()) return false
        val pm = ctx.packageManager ?: return false
        return pm.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ||
            (Build.VERSION.SDK_INT >= 29 && (pm.hasSystemFeature(PackageManager.FEATURE_FACE) || pm.hasSystemFeature(PackageManager.FEATURE_IRIS)))
    }

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
            backendName = backendId,
            message = "Android CredentialManager registration requires androidx.credentials activity delegation."
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
            backendName = backendId,
            message = "Android CredentialManager assertion requires androidx.credentials activity delegation."
        )
    }
}

internal actual fun createPlatformWebAuthnProvider(): WebAuthnProvider = AndroidWebAuthnProvider()
