package com.nexustools.knode.webauthn.jvm

import com.nexustools.knode.webauthn.WebAuthnCreateOptions
import com.nexustools.knode.webauthn.WebAuthnCredential
import com.nexustools.knode.webauthn.WebAuthnGetOptions
import com.nexustools.knode.webauthn.WebAuthnProvider
import com.nexustools.knode.webauthn.WebAuthnUnsupportedException
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * JVM desktop [WebAuthnProvider] probing OS-level WebAuthn / FIDO2 / Passkey readiness:
 * - Windows: verifies `System32\webauthn.dll` and WinRT `KeyCredentialManager::IsSupportedAsync`.
 * - Linux: scans `/sys/class/hidraw/hidraw*` report descriptors for FIDO usage page (`0xF1D0`)
 *   and checks `libfido2` / `fido2-token`.
 * - macOS: probes `AuthenticationServices.framework` and biometric readiness.
 */
internal class JvmWebAuthnProvider : WebAuthnProvider {
    private val osName = System.getProperty("os.name").orEmpty().lowercase()
    private val isWindows = "win" in osName
    private val isLinux = "linux" in osName
    private val isMac = "mac" in osName || "darwin" in osName

    override val backendId: String = when {
        isWindows -> "jvm-windows-webauthn"
        isLinux -> "jvm-linux-fido2"
        isMac -> "jvm-macos-webauthn"
        else -> "jvm-generic"
    }

    override val isSupported: Boolean
        get() = when {
            isWindows -> resolveWindowsWebAuthnDll().isFile
            isLinux -> hasLinuxFidoHidDevice() || hasLibFido2OrCli()
            isMac -> File("/System/Library/Frameworks/AuthenticationServices.framework").exists()
            else -> false
        }

    override suspend fun isUserVerifyingPlatformAuthenticatorAvailable(): Boolean = when {
        isWindows -> probeWindowsPlatformAuthenticator()
        isMac -> probeMacPlatformAuthenticator()
        isLinux -> false
        else -> false
    }

    override suspend fun create(options: WebAuthnCreateOptions): WebAuthnCredential {
        if (!isSupported) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "WebAuthn platform authenticator / FIDO2 stack is unavailable on $backendId."
            )
        }
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
            backendName = backendId,
            message = "Interactive WebAuthn registration on JVM requires a native target or an injected WebAuthnProvider."
        )
    }

    override suspend fun get(options: WebAuthnGetOptions): WebAuthnCredential {
        if (!isSupported) {
            throw WebAuthnUnsupportedException(
                errorName = WebAuthnUnsupportedException.NOT_SUPPORTED_ERROR,
                backendName = backendId,
                message = "WebAuthn platform authenticator / FIDO2 stack is unavailable on $backendId."
            )
        }
        throw WebAuthnUnsupportedException(
            errorName = WebAuthnUnsupportedException.NOT_ALLOWED_ERROR,
            backendName = backendId,
            message = "Interactive WebAuthn assertion on JVM requires a native target or an injected WebAuthnProvider."
        )
    }

    private fun resolveWindowsWebAuthnDll(): File {
        val sysRoot = System.getenv("SystemRoot") ?: System.getenv("WINDIR") ?: "C:\\Windows"
        return File(sysRoot, "System32\\webauthn.dll")
    }

    private fun probeWindowsPlatformAuthenticator(): Boolean {
        if (!resolveWindowsWebAuthnDll().isFile) return false
        val sysRoot = System.getenv("SystemRoot") ?: System.getenv("WINDIR") ?: "C:\\Windows"
        val ps = File(sysRoot, "System32\\WindowsPowerShell\\v1.0\\powershell.exe")
        val exe = if (ps.isFile) ps.absolutePath else "powershell.exe"
        val out = runBoundedProcess(
            listOf(
                exe, "-NoProfile", "-NonInteractive", "-Command",
                "try { [Windows.Security.Credentials.KeyCredentialManager, Windows.Security.Credentials, ContentType=WindowsRuntime]::IsSupportedAsync().GetAwaiter().GetResult() } catch { 'False' }"
            ),
            timeoutMs = 2_500L
        )?.trim().orEmpty()
        return out.equals("True", ignoreCase = true)
    }

    private fun probeMacPlatformAuthenticator(): Boolean {
        if (!File("/System/Library/Frameworks/AuthenticationServices.framework").exists()) return false
        val out = runBoundedProcess(listOf("bioutil", "-r"), timeoutMs = 1_500L)?.lowercase().orEmpty()
        return "biometrics for unlock: 1" in out || "effective" in out
    }

    private fun hasLinuxFidoHidDevice(): Boolean {
        val root = File("/sys/class/hidraw")
        val dirs = root.listFiles() ?: return false
        for (dir in dirs) {
            val descFile = File(dir, "device/report_descriptor")
            if (!descFile.isFile || !descFile.canRead()) continue
            val bytes = try {
                descFile.readBytes()
            } catch (_: Throwable) {
                continue
            }
            if (containsFidoUsagePage(bytes)) return true
        }
        return false
    }

    private fun hasLibFido2OrCli(): Boolean {
        val candidates = listOf(
            "/usr/lib/x86_64-linux-gnu/libfido2.so.1",
            "/usr/lib/aarch64-linux-gnu/libfido2.so.1",
            "/usr/lib/libfido2.so.1",
            "/usr/lib64/libfido2.so.1",
            "/usr/bin/fido2-token"
        )
        return candidates.any { File(it).exists() }
    }

    private fun containsFidoUsagePage(descriptor: ByteArray): Boolean {
        // HID Global item Usage Page (2 bytes): 0x06, 0xD0, 0xF1 (0xF1D0 = FIDO Alliance)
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

    private fun runBoundedProcess(cmd: List<String>, timeoutMs: Long): String? = try {
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val done = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!done) {
            proc.destroyForcibly()
            null
        } else {
            proc.inputStream.bufferedReader().use { it.readText() }
        }
    } catch (_: Throwable) {
        null
    }
}
