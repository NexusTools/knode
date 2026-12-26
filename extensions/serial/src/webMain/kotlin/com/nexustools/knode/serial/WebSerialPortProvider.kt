package com.nexustools.knode.serial

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Browser (`jsMain` & `wasmJsMain`) [SerialPortProvider] backed by W3C `navigator.serial` (Web Serial).
 */
internal class WebSerialPortProvider : SerialPortProvider {
    override val backendId: String = "web-serial"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val isSupported: Boolean
        get() = WebSerialInterop.isSupported()

    override suspend fun listPorts(): List<SerialPortInfo> {
        if (!isSupported) {
            throw SerialUnsupportedException("Web Serial (navigator.serial) is unavailable.")
        }
        val encoded = suspendCancellableCoroutine<String> { cont ->
            WebSerialInterop.listPorts(
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
            )
        }
        if (encoded.isEmpty()) return emptyList()
        return encoded.split('\u001E').mapNotNull { rec ->
            val parts = rec.split('\u001F')
            val id = parts.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val vid = parts.getOrNull(1)?.toIntOrNull()
            val pid = parts.getOrNull(2)?.toIntOrNull()
            SerialPortInfo(
                path = id,
                id = id,
                displayName = id,
                vendorId = vid,
                productId = pid
            )
        }
    }

    override suspend fun open(pathOrId: String, config: SerialConfig): SerialPortHandle {
        if (!isSupported) {
            throw SerialUnsupportedException("Web Serial (navigator.serial) is unavailable.")
        }
        config.validate()
        val parityStr = when (config.parity) {
            SerialParity.NONE -> "none"
            SerialParity.EVEN -> "even"
            SerialParity.ODD -> "odd"
            SerialParity.MARK, SerialParity.SPACE ->
                throw SerialException(SerialException.NOT_SUPPORTED_ERROR, "Web Serial does not support ${config.parity} parity.")
        }
        val resolvedId = suspendCancellableCoroutine<String> { cont ->
            WebSerialInterop.openPort(
                portId = pathOrId,
                baudRate = config.baudRate,
                dataBits = config.dataBits,
                parity = parityStr,
                stopBits = config.stopBits,
                onResult = { cont.resume(it) },
                onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
            )
        }
        return WebSerialPortHandle(resolvedId, config, scope)
    }

    private class WebSerialPortHandle(
        override val portId: String,
        override val config: SerialConfig,
        private val scope: CoroutineScope
    ) : SerialPortHandle {
        private var openFlag: Boolean = true

        override val isOpen: Boolean
            get() = openFlag

        override fun read(maxBytes: Int): KNodePromise<ByteArray> {
            val loop = KNodeEventLoop.currentOrNull()
            if (maxBytes <= 0) {
                return KNodePromise.reject(SerialException(SerialException.TYPE_ERROR, "maxBytes must be > 0."), loop)
            }
            if (!openFlag) {
                return KNodePromise.reject(SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed."), loop)
            }
            return KNodePromise.async(scope, loop) {
                val hex = suspendCancellableCoroutine<String> { cont ->
                    WebSerialInterop.readPort(
                        portId = portId,
                        maxBytes = maxBytes,
                        onResultHex = { cont.resume(it) },
                        onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
                    )
                }
                hexToBytes(hex)
            }
        }

        override fun write(data: ByteArray): KNodePromise<Int> {
            val loop = KNodeEventLoop.currentOrNull()
            if (!openFlag) {
                return KNodePromise.reject(SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed."), loop)
            }
            return KNodePromise.async(scope, loop) {
                if (data.isEmpty()) return@async 0
                suspendCancellableCoroutine { cont ->
                    WebSerialInterop.writePort(
                        portId = portId,
                        hexBytes = bytesToHex(data),
                        onResultCount = { cont.resume(it) },
                        onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
                    )
                }
            }
        }

        override fun setDtr(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            if (!openFlag) {
                return KNodePromise.reject(SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed."), loop)
            }
            return KNodePromise.async(scope, loop) {
                suspendCancellableCoroutine<Unit> { cont ->
                    WebSerialInterop.setSignals(
                        portId = portId,
                        dtr = enabled,
                        rts = null,
                        onResult = { cont.resume(Unit) },
                        onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
                    )
                }
            }
        }

        override fun setRts(enabled: Boolean): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            if (!openFlag) {
                return KNodePromise.reject(SerialException(SerialException.INVALID_STATE_ERROR, "Serial port '$portId' is closed."), loop)
            }
            return KNodePromise.async(scope, loop) {
                suspendCancellableCoroutine<Unit> { cont ->
                    WebSerialInterop.setSignals(
                        portId = portId,
                        dtr = null,
                        rts = enabled,
                        onResult = { cont.resume(Unit) },
                        onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
                    )
                }
            }
        }

        override fun close(): KNodePromise<Unit> {
            val loop = KNodeEventLoop.currentOrNull()
            if (!openFlag) {
                return KNodePromise.resolve(Unit, loop)
            }
            openFlag = false
            return KNodePromise.async(scope, loop) {
                suspendCancellableCoroutine<Unit> { cont ->
                    WebSerialInterop.closePort(
                        portId = portId,
                        onResult = { cont.resume(Unit) },
                        onError = { name, msg -> cont.resumeWithException(SerialException(name, msg)) }
                    )
                }
            }
        }

        private fun bytesToHex(bytes: ByteArray): String {
            val chars = "0123456789abcdef"
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append(chars[(v ushr 4) and 0xF])
                sb.append(chars[v and 0xF])
            }
            return sb.toString()
        }

        private fun hexToBytes(hex: String): ByteArray {
            val len = hex.length / 2
            val out = ByteArray(len)
            for (i in 0 until len) {
                val hi = hex[i * 2].digitToIntOrNull(16) ?: 0
                val lo = hex[i * 2 + 1].digitToIntOrNull(16) ?: 0
                out[i] = ((hi shl 4) or lo).toByte()
            }
            return out
        }
    }
}

internal actual fun createPlatformSerialPortProvider(): SerialPortProvider = WebSerialPortProvider()
