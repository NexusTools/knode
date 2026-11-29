package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeDuplex
import com.nexustools.knode.promise.KNodePromise

/**
 * Full-duplex framed local IPC connection exchanging [IpcPacket]s, raw binary frames,
 * OS file descriptors / Win32 handles ([IpcDescriptorHandle]), [KNodePromise] / `suspend`
 * async operations, and [KNodeDuplex] stream views.
 */
interface IpcConnection : KNodeDisposable {
    val state: IpcConnectionState
    val isClosed: Boolean

    override val isDisposed: Boolean
        get() = isClosed

    val supportsDescriptorPassing: Boolean
        get() = false

    fun sendPacket(packet: IpcPacket): Boolean

    fun receivePacket(timeoutMs: Int = 250): IpcPacket?

    fun sendBody(bodyBytes: ByteArray): Boolean

    fun readBody(timeoutMs: Int = 250): ByteArray?

    fun close()

    override fun dispose() {
        close()
    }

    fun sendDescriptor(
        descriptor: IpcDescriptorHandle,
        metadata: IpcPacket? = null
    ): Boolean {
        throw KNodeUnsupportedCapabilityException(
            "OS descriptor/handle passing is not supported on this IPC connection."
        )
    }

    fun receiveDescriptor(timeoutMs: Int = 250): Pair<IpcDescriptorHandle, IpcPacket?>? {
        throw KNodeUnsupportedCapabilityException(
            "OS descriptor/handle passing is not supported on this IPC connection."
        )
    }

    fun sendPacketPromise(packet: IpcPacket): KNodePromise<Boolean> =
        IpcAsyncExecutor.submitPromise { sendPacket(packet) }

    fun receivePacketPromise(timeoutMs: Int = 250): KNodePromise<IpcPacket?> =
        IpcAsyncExecutor.submitPromise { receivePacket(timeoutMs) }

    fun requestPacketPromise(
        request: IpcPacket,
        timeoutMs: Int = 5_000
    ): KNodePromise<IpcPacket?> =
        IpcAsyncExecutor.submitPromise {
            if (!sendPacket(request)) {
                null
            } else {
                receivePacket(timeoutMs)
            }
        }

    fun sendBodyPromise(bodyBytes: ByteArray): KNodePromise<Boolean> =
        IpcAsyncExecutor.submitPromise { sendBody(bodyBytes) }

    fun readBodyPromise(timeoutMs: Int = 250): KNodePromise<ByteArray?> =
        IpcAsyncExecutor.submitPromise { readBody(timeoutMs) }

    fun closePromise(): KNodePromise<Unit> =
        IpcAsyncExecutor.submitPromise { close() }

    suspend fun sendPacketAsync(packet: IpcPacket): Boolean =
        sendPacketPromise(packet).await()

    suspend fun receivePacketAsync(timeoutMs: Int = 250): IpcPacket? =
        receivePacketPromise(timeoutMs).await()

    suspend fun requestPacketAsync(
        request: IpcPacket,
        timeoutMs: Int = 5_000
    ): IpcPacket? = requestPacketPromise(request, timeoutMs).await()

    suspend fun sendBodyAsync(bodyBytes: ByteArray): Boolean =
        sendBodyPromise(bodyBytes).await()

    suspend fun readBodyAsync(timeoutMs: Int = 250): ByteArray? =
        readBodyPromise(timeoutMs).await()

    suspend fun closeAsync() {
        closePromise().await()
    }

    fun onPacket(listener: (IpcPacket) -> Unit): KNodeDisposable

    fun onClose(listener: () -> Unit): KNodeDisposable

    fun onError(listener: (Throwable) -> Unit): KNodeDisposable

    fun asDuplexStream(): KNodeDuplex
}
