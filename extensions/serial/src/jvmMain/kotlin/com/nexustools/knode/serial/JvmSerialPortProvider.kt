package com.nexustools.knode.serial

import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * JVM desktop (`jvmMain`) [SerialPortProvider] delegating via JDK 22+ `java.lang.foreign` FFM to
 * Windows Win32 COM (`kernel32`/`setupapi`/`advapi32`) or Linux/macOS POSIX `termios` (`libc`).
 */
internal class JvmSerialPortProvider : SerialPortProvider {
    override val backendId: String = "jvm-ffm-serial"

    private val osName: String = System.getProperty("os.name").orEmpty().lowercase()
    private val isWindows: Boolean = "win" in osName
    private val isLinux: Boolean = "linux" in osName
    private val isMacOs: Boolean = "mac" in osName || "darwin" in osName

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val windowsBridge by lazy { if (isWindows) JvmWindowsSerialFfmBridge() else null }
    private val posixBridge by lazy { if (isLinux || isMacOs) JvmPosixSerialFfmBridge(isMacOs) else null }

    override val isSupported: Boolean
        get() = when {
            isWindows -> windowsBridge?.isAvailable == true
            isLinux || isMacOs -> posixBridge?.isAvailable == true
            else -> false
        }

    override suspend fun listPorts(): List<SerialPortInfo> = KNodeIoDispatcher.shared.run {
        when {
            isWindows -> {
                val b = windowsBridge
                if (b == null || !b.isAvailable) {
                    throw SerialUnsupportedException("Windows serial FFM bridge is unavailable.")
                }
                b.listPorts()
            }
            isLinux || isMacOs -> {
                val b = posixBridge
                if (b == null || !b.isAvailable) {
                    throw SerialUnsupportedException("POSIX serial FFM bridge is unavailable.")
                }
                b.listPorts()
            }
            else -> throw SerialUnsupportedException("Serial port enumeration is unsupported on JVM OS '$osName'.")
        }
    }

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle {
        config.validate()
        return KNodeIoDispatcher.shared.run {
            when {
                isWindows -> {
                    val b = windowsBridge
                    if (b == null || !b.isAvailable) {
                        throw SerialUnsupportedException("Windows serial FFM bridge is unavailable.")
                    }
                    b.open(pathOrId, config, scope)
                }
                isLinux || isMacOs -> {
                    val b = posixBridge
                    if (b == null || !b.isAvailable) {
                        throw SerialUnsupportedException("POSIX serial FFM bridge is unavailable.")
                    }
                    b.open(pathOrId, config, scope)
                }
                else -> throw SerialUnsupportedException("Serial port access is unsupported on JVM OS '$osName'.")
            }
        }
    }
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = JvmSerialPortProvider()
