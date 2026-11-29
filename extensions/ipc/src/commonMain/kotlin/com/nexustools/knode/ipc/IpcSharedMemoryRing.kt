package com.nexustools.knode.ipc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.codecs.ByteBuffer
import com.nexustools.knode.codecs.ByteOrder
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Lock-free single-producer / single-consumer (SPSC) shared-memory ring buffer layered over an
 * OS-backed [IpcSharedMemoryRegion] (`CreateFileMappingW`/`MapViewOfFile` on Windows,
 * `shm_open`/`memfd_create`/`mmap` on Linux and macOS, mapped memory on JVM).
 *
 * Control header layout (64 bytes):
 * - `[0..3]`: magic (`0x4B53484D`, `"KSHM"`)
 * - `[4..7]`: format version (`1`)
 * - `[8..11]`: data region byte capacity
 * - `[16..23]`: monotonically increasing `writeOffset` (updated only by producer)
 * - `[32..39]`: monotonically increasing `readOffset` (updated only by consumer)
 */
@OptIn(ExperimentalAtomicApi::class)
class IpcSharedMemoryRing private constructor(
    private val region: IpcSharedMemoryRegion,
    val capacity: Int,
    private val unlinkOnClose: Boolean
) {
    private val closedFlag = AtomicBoolean(false)

    val name: String
        get() = region.name

    val isClosed: Boolean
        get() = closedFlag.load() || region.isClosed

    val descriptorHandle: IpcDescriptorHandle?
        get() = region.descriptorHandle

    val availableToRead: Int
        get() {
            if (isClosed) return 0
            region.memoryBarrier()
            val w = region.readInt64Volatile(OFFSET_WRITE)
            val r = region.readInt64Volatile(OFFSET_READ)
            return (w - r).coerceIn(0L, capacity.toLong()).toInt()
        }

    val availableToWrite: Int
        get() {
            if (isClosed) return 0
            region.memoryBarrier()
            val w = region.readInt64Volatile(OFFSET_WRITE)
            val r = region.readInt64Volatile(OFFSET_READ)
            return (capacity.toLong() - (w - r)).coerceIn(0L, capacity.toLong()).toInt()
        }

    /**
     * Attempts a wait-free write of a 4-byte length-prefixed binary [payload]. Returns `false` if the
     * ring does not currently have enough free space or is closed.
     */
    fun tryWriteFrame(payload: ByteArray): Boolean {
        if (isClosed || payload.isEmpty()) return false
        val needed = 4 + payload.size
        if (needed > capacity) {
            throw IpcException(
                "SHM frame size $needed exceeds ring capacity=$capacity.",
                code = "EMSGSIZE"
            )
        }
        region.memoryBarrier()
        val w = region.readInt64Volatile(OFFSET_WRITE)
        val r = region.readInt64Volatile(OFFSET_READ)
        val used = w - r
        if (used < 0L || capacity.toLong() - used < needed.toLong()) {
            return false
        }

        val lenBuf = ByteArray(4)
        lenBuf[0] = (payload.size and 0xFF).toByte()
        lenBuf[1] = ((payload.size ushr 8) and 0xFF).toByte()
        lenBuf[2] = ((payload.size ushr 16) and 0xFF).toByte()
        lenBuf[3] = ((payload.size ushr 24) and 0xFF).toByte()

        writeRingBytes(w, lenBuf, 0, 4)
        writeRingBytes(w + 4L, payload, 0, payload.size)

        region.memoryBarrier()
        region.writeInt64Volatile(OFFSET_WRITE, w + needed.toLong())
        region.memoryBarrier()
        return true
    }

    /**
     * Attempts a wait-free read of the next length-prefixed binary frame, returning `null` if empty.
     */
    fun tryReadFrame(): ByteArray? {
        if (isClosed) return null
        region.memoryBarrier()
        val w = region.readInt64Volatile(OFFSET_WRITE)
        val r = region.readInt64Volatile(OFFSET_READ)
        val available = w - r
        if (available < 4L) {
            return null
        }

        val lenBuf = ByteArray(4)
        readRingBytes(r, lenBuf, 0, 4)
        val len = (lenBuf[0].toInt() and 0xFF) or
            ((lenBuf[1].toInt() and 0xFF) shl 8) or
            ((lenBuf[2].toInt() and 0xFF) shl 16) or
            ((lenBuf[3].toInt() and 0xFF) shl 24)
        if (len <= 0 || len > capacity - 4 || available < 4L + len.toLong()) {
            return null
        }

        val payload = ByteArray(len)
        readRingBytes(r + 4L, payload, 0, len)

        region.memoryBarrier()
        region.writeInt64Volatile(OFFSET_READ, r + 4L + len.toLong())
        region.memoryBarrier()
        return payload
    }

    fun tryWriteBuffer(buffer: KNodeBuffer): Boolean =
        tryWriteFrame(buffer.toByteArray())

    fun tryWriteByteBuffer(buffer: ByteBuffer): Boolean =
        tryWriteFrame(buffer.remainingByteArray())

    fun tryReadBuffer(): KNodeBuffer? =
        tryReadFrame()?.let { KNodeBuffer.wrap(it) }

    fun tryReadByteBuffer(byteOrder: ByteOrder = ByteOrder.BIG_ENDIAN): ByteBuffer? =
        tryReadFrame()?.let { ByteBuffer.wrap(it, byteOrder = byteOrder) }

    fun tryWritePacket(packet: IpcPacket): Boolean =
        tryWriteFrame(BinaryJson.encodeValue(packet.toBinaryValue()))

    fun tryReadPacket(): IpcPacket? {
        val frame = tryReadFrame() ?: return null
        return IpcPacket.fromBinaryJsonBytes(frame)
    }

    fun close() {
        if (!closedFlag.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        region.close(unlinkOnClose = unlinkOnClose)
    }

    private fun writeRingBytes(logicalOffset: Long, src: ByteArray, srcOffset: Int, length: Int) {
        val start = ((logicalOffset % capacity.toLong()) + capacity.toLong()).toInt() % capacity
        val firstPart = minOf(length, capacity - start)
        region.writeBytes(HEADER_SIZE_BYTES + start, src, srcOffset, firstPart)
        if (firstPart < length) {
            region.writeBytes(HEADER_SIZE_BYTES, src, srcOffset + firstPart, length - firstPart)
        }
    }

    private fun readRingBytes(logicalOffset: Long, dst: ByteArray, dstOffset: Int, length: Int) {
        val start = ((logicalOffset % capacity.toLong()) + capacity.toLong()).toInt() % capacity
        val firstPart = minOf(length, capacity - start)
        region.readBytes(HEADER_SIZE_BYTES + start, dst, dstOffset, firstPart)
        if (firstPart < length) {
            region.readBytes(HEADER_SIZE_BYTES, dst, dstOffset + firstPart, length - firstPart)
        }
    }

    companion object {
        const val HEADER_SIZE_BYTES: Int = 64
        const val MAGIC: Int = 0x4B53484D // "KSHM"
        const val FORMAT_VERSION: Int = 1

        private const val OFFSET_MAGIC = 0
        private const val OFFSET_VERSION = 4
        private const val OFFSET_CAPACITY = 8
        private const val OFFSET_WRITE = 16
        private const val OFFSET_READ = 32

        val isSupported: Boolean
            get() = PlatformIpcSharedMemoryDriver.isSupported

        fun create(
            name: String,
            capacityBytes: Int = 65_536,
            unlinkOnClose: Boolean = true
        ): IpcSharedMemoryRing {
            require(name.isNotBlank()) { "Shared memory ring name must not be blank." }
            require(capacityBytes >= 64) { "Shared memory ring capacityBytes must be >= 64, got $capacityBytes." }
            val totalBytes = HEADER_SIZE_BYTES + capacityBytes
            val region = PlatformIpcSharedMemoryDriver.create(name, totalBytes)
            region.writeInt32Volatile(OFFSET_MAGIC, 0)
            region.writeInt32Volatile(OFFSET_VERSION, FORMAT_VERSION)
            region.writeInt32Volatile(OFFSET_CAPACITY, capacityBytes)
            region.writeInt64Volatile(OFFSET_WRITE, 0L)
            region.writeInt64Volatile(OFFSET_READ, 0L)
            region.memoryBarrier()
            region.writeInt32Volatile(OFFSET_MAGIC, MAGIC)
            region.memoryBarrier()
            return IpcSharedMemoryRing(region, capacityBytes, unlinkOnClose = unlinkOnClose)
        }

        fun open(name: String, capacityBytes: Int = 65_536): IpcSharedMemoryRing {
            require(name.isNotBlank()) { "Shared memory ring name must not be blank." }
            require(capacityBytes >= 64) { "Shared memory ring capacityBytes must be >= 64, got $capacityBytes." }
            val totalBytes = HEADER_SIZE_BYTES + capacityBytes
            val region = PlatformIpcSharedMemoryDriver.open(name, totalBytes)
            return validateAndWrap(region, expectedCapacity = capacityBytes, unlinkOnClose = false)
        }

        fun openDescriptor(
            handle: IpcDescriptorHandle,
            capacityBytes: Int = 65_536
        ): IpcSharedMemoryRing {
            require(capacityBytes >= 64) { "Shared memory ring capacityBytes must be >= 64, got $capacityBytes." }
            val totalBytes = HEADER_SIZE_BYTES + capacityBytes
            val region = PlatformIpcSharedMemoryDriver.openDescriptor(handle, totalBytes)
            return validateAndWrap(region, expectedCapacity = capacityBytes, unlinkOnClose = false)
        }

        private fun validateAndWrap(
            region: IpcSharedMemoryRegion,
            expectedCapacity: Int,
            unlinkOnClose: Boolean
        ): IpcSharedMemoryRing {
            region.memoryBarrier()
            val magic = region.readInt32Volatile(OFFSET_MAGIC)
            val version = region.readInt32Volatile(OFFSET_VERSION)
            val cap = region.readInt32Volatile(OFFSET_CAPACITY)
            if (magic != MAGIC || version != FORMAT_VERSION || cap <= 0 || cap > expectedCapacity) {
                region.close(unlinkOnClose = false)
                throw IpcException(
                    "Invalid KSHM shared memory header (magic=$magic, version=$version, cap=$cap).",
                    code = "EINVAL"
                )
            }
            return IpcSharedMemoryRing(region, cap, unlinkOnClose = unlinkOnClose)
        }
    }
}
