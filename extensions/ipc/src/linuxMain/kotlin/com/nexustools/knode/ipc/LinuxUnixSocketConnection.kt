@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.posix.EAGAIN
import platform.posix.EINTR
import platform.posix.EWOULDBLOCK
import platform.posix.MSG_NOSIGNAL
import platform.posix.POLLERR
import platform.posix.POLLHUP
import platform.posix.POLLIN
import platform.posix.POLLNVAL
import platform.posix.SHUT_RDWR
import platform.posix.close
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.posix_errno
import platform.posix.send
import platform.posix.shutdown
import platform.posix.write
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Linux `AF_UNIX` `SOCK_STREAM` [IpcConnection] (`linuxX64` / `linuxArm64`) with
 * `SCM_RIGHTS` file descriptor passing.
 */
internal class LinuxUnixSocketConnection(
    private val fd: Int,
    maxPacketBytes: Int = IpcPacketFramer.MAX_PACKET_BYTES
) : BaseFramedIpcConnection(maxPacketBytes = maxPacketBytes) {

    private val closeStateLock = KNodePlatformLock()
    private var wakeReadFd: Int = -1
    private var wakeWriteFd: Int = -1
    private var activeWaiters: Int = 0
    private var transportClosed: Boolean = fd < 0
    private var fdsClosed: Boolean = fd < 0
    private val receivedFdsMutex = KNodePlatformLock()
    private val receivedFds = ArrayDeque<Int>()

    init {
        if (fd >= 0) {
            val wakePair = memScoped {
                val fds = allocArray<IntVar>(2)
                if (pipe(fds) == 0) (fds[0] to fds[1]) else null
            }
            if (wakePair != null) {
                LinuxUnixSocketAddressHelper.setCloseOnExec(wakePair.first)
                LinuxUnixSocketAddressHelper.setCloseOnExec(wakePair.second)
                LinuxUnixSocketAddressHelper.setNonBlocking(wakePair.first)
                LinuxUnixSocketAddressHelper.setNonBlocking(wakePair.second)
                wakeReadFd = wakePair.first
                wakeWriteFd = wakePair.second
            }
        } else {
            close()
        }
    }

    override val supportsDescriptorPassing: Boolean
        get() = !isClosed

    override fun sendDescriptor(
        descriptor: IpcDescriptorHandle,
        metadata: IpcPacket?
    ): Boolean {
        if (isClosed || !descriptor.isValid || descriptor.kind != IpcDescriptorHandle.Kind.POSIX_FD) {
            return false
        }
        val fdToSend = descriptor.rawHandle.toInt()
        if (fdToSend < 0) return false

        val envelopeHeaders = LinkedHashMap<String, String>(descriptor.metadata.size + 1)
        for ((k, v) in descriptor.metadata) {
            envelopeHeaders[k] = v
        }
        envelopeHeaders[HEADER_HANDLE_KIND] = descriptor.kind.name

        val envelope = IpcPacket(
            id = metadata?.id ?: 0L,
            type = DESCRIPTOR_ENVELOPE_TYPE,
            channel = metadata?.channel ?: "",
            payload = metadata?.toBinaryValue() ?: BinaryValue.Null,
            headers = envelopeHeaders
        )
        val bodyBytes = envelope.toBinaryJsonBytes()
        return sendFramedWithWriter(bodyBytes) { framed ->
            LinuxScmRightsHelper.sendFrameWithFd(fd, framed, fdToSend)
        }
    }

    override fun receiveDescriptor(timeoutMs: Int): Pair<IpcDescriptorHandle, IpcPacket?>? {
        if (isClosed) return null
        val skippedBodies = mutableListOf<ByteArray>()
        var found: Pair<IpcDescriptorHandle, IpcPacket?>? = null
        try {
            while (!isClosed) {
                val body = readBody(timeoutMs) ?: break
                val packet = IpcPacketFramer.decodePacket(body, maxPacketBytes)
                if (packet != null && packet.type == DESCRIPTOR_ENVELOPE_TYPE) {
                    val passedFd = receivedFdsMutex.withLock {
                        if (receivedFds.isNotEmpty()) receivedFds.removeFirst() else -1
                    }
                    if (passedFd < 0) continue

                    val userMeta = LinkedHashMap<String, String>()
                    for ((k, v) in packet.headers) {
                        if (k != HEADER_HANDLE_KIND) {
                            userMeta[k] = v
                        }
                    }
                    val desc = IpcDescriptorHandle(
                        rawHandle = passedFd.toLong(),
                        kind = IpcDescriptorHandle.Kind.POSIX_FD,
                        ownsHandle = true,
                        metadata = userMeta
                    )
                    val userPacket = if (!packet.payload.isNull) {
                        IpcPacket.fromBinaryValue(packet.payload)
                    } else {
                        null
                    }
                    found = desc to userPacket
                    break
                } else {
                    skippedBodies.add(body)
                    if (skippedBodies.size >= 64) break
                }
            }
        } finally {
            for (i in skippedBodies.lastIndex downTo 0) {
                enqueueBufferedFrame(skippedBodies[i])
            }
        }
        return found
    }

    override fun writeFrameBytes(framedBytes: ByteArray): Boolean {
        var offset = 0
        framedBytes.usePinned { pinned ->
            val basePtr = pinned.addressOf(0).reinterpret<ByteVar>()
            while (offset < framedBytes.size) {
                if (isClosed) return false
                val n = send(fd, basePtr + offset, (framedBytes.size - offset).convert(), MSG_NOSIGNAL).toInt()
                if (n < 0) {
                    val err = posix_errno()
                    if (err == EINTR) continue
                    close()
                    return false
                }
                if (n == 0) {
                    close()
                    return false
                }
                offset += n
            }
        }
        return true
    }

    override fun readFrameBytes(
        count: Int,
        initialTimeoutMs: Int,
        isHeader: Boolean
    ): ByteArray? {
        val initialDeadline: TimeMark? = if (initialTimeoutMs > 0) {
            TimeSource.Monotonic.markNow() + initialTimeoutMs.milliseconds
        } else {
            null
        }
        var completionDeadline: TimeMark? = if (!isHeader && initialTimeoutMs > 0) {
            TimeSource.Monotonic.markNow() + initialTimeoutMs.milliseconds
        } else {
            null
        }

        val out = ByteArray(count)
        var offset = 0
        val newFds = mutableListOf<Int>()
        while (offset < count) {
            if (isClosed) return null

            val pollWaitMs: Int = when {
                isHeader && offset == 0 -> when {
                    initialTimeoutMs == 0 -> 0
                    initialDeadline != null -> {
                        val rem = -initialDeadline.elapsedNow().inWholeMilliseconds
                        if (rem <= 0L) return null
                        rem.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    }
                    else -> -1
                }
                else -> {
                    val activeDeadline = if (isHeader) {
                        if (completionDeadline == null) {
                            val compMs = computeFrameCompletionTimeoutMs(initialTimeoutMs)
                            completionDeadline = if (compMs > 0) {
                                TimeSource.Monotonic.markNow() + compMs.milliseconds
                            } else {
                                null
                            }
                        }
                        completionDeadline
                    } else {
                        completionDeadline
                    }
                    if (activeDeadline != null) {
                        val rem = -activeDeadline.elapsedNow().inWholeMilliseconds
                        if (rem <= 0L) {
                            close()
                            return null
                        }
                        rem.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    } else {
                        -1
                    }
                }
            }

            if (!waitReadable(pollWaitMs)) {
                if (offset > 0 || !isHeader) {
                    close()
                }
                return null
            }

            newFds.clear()
            val n = LinuxScmRightsHelper.recvWithOptionalFds(fd, out, offset, count - offset, newFds)
            if (newFds.isNotEmpty()) {
                receivedFdsMutex.withLock {
                    for (rfd in newFds) {
                        receivedFds.addLast(rfd)
                    }
                }
            }
            if (n < 0) {
                val err = posix_errno()
                if (err == EINTR || err == EAGAIN || err == EWOULDBLOCK) {
                    continue
                }
                close()
                return null
            }
            if (n == 0) {
                close()
                return null
            }
            offset += n
        }
        return out
    }

    override fun closeTransport() {
        var closeFd = -1
        var closeWakeRead = -1
        var closeWakeWrite = -1
        closeStateLock.withLock {
            if (transportClosed) return@withLock
            transportClosed = true
            if (wakeWriteFd >= 0) {
                memScoped {
                    val signalByte = alloc<ByteVar>()
                    write(wakeWriteFd, signalByte.ptr, 1.convert())
                }
            }
            if (fd >= 0) {
                shutdown(fd, SHUT_RDWR)
            }
            if (activeWaiters == 0 && !fdsClosed) {
                fdsClosed = true
                closeFd = fd
                closeWakeRead = wakeReadFd
                closeWakeWrite = wakeWriteFd
                wakeReadFd = -1
                wakeWriteFd = -1
            }
        }
        if (closeFd >= 0) close(closeFd)
        if (closeWakeRead >= 0) close(closeWakeRead)
        if (closeWakeWrite >= 0) close(closeWakeWrite)
        receivedFdsMutex.withLock {
            while (receivedFds.isNotEmpty()) {
                val leakedFd = receivedFds.removeFirst()
                if (leakedFd >= 0) close(leakedFd)
            }
        }
    }

    private fun waitReadable(timeoutMs: Int): Boolean {
        var wRead = -1
        val acquired = closeStateLock.withLock {
            if (transportClosed || fdsClosed || fd < 0) {
                false
            } else {
                activeWaiters++
                wRead = wakeReadFd
                true
            }
        }
        if (!acquired) return false
        try {
            return memScoped {
                val hasWakePipe = wRead >= 0
                val pfds = allocArray<pollfd>(if (hasWakePipe) 2 else 1)
                pfds[0].fd = fd
                pfds[0].events = POLLIN.toShort()
                pfds[0].revents = 0
                if (hasWakePipe) {
                    pfds[1].fd = wRead
                    pfds[1].events = POLLIN.toShort()
                    pfds[1].revents = 0
                }
                val nfds = if (hasWakePipe) 2 else 1
                while (!isClosed) {
                    if (closeStateLock.withLock { transportClosed }) return@memScoped false
                    val rc = poll(pfds, nfds.convert(), timeoutMs)
                    if (rc > 0) {
                        if (hasWakePipe && (pfds[1].revents.toInt() and (POLLIN or POLLHUP or POLLERR or POLLNVAL)) != 0) {
                            return@memScoped false
                        }
                        val rev = pfds[0].revents.toInt()
                        if ((rev and (POLLERR or POLLNVAL)) != 0 && (rev and POLLIN) == 0) {
                            return@memScoped false
                        }
                        return@memScoped (rev and (POLLIN or POLLHUP)) != 0
                    }
                    if (rc == 0) return@memScoped false
                    if (posix_errno() != EINTR) return@memScoped false
                }
                false
            }
        } finally {
            var closeFd = -1
            var closeWakeRead = -1
            var closeWakeWrite = -1
            closeStateLock.withLock {
                activeWaiters--
                if (transportClosed && activeWaiters == 0 && !fdsClosed) {
                    fdsClosed = true
                    closeFd = fd
                    closeWakeRead = wakeReadFd
                    closeWakeWrite = wakeWriteFd
                    wakeReadFd = -1
                    wakeWriteFd = -1
                }
            }
            if (closeFd >= 0) close(closeFd)
            if (closeWakeRead >= 0) close(closeWakeRead)
            if (closeWakeWrite >= 0) close(closeWakeWrite)
        }
    }

    private companion object {
        const val DESCRIPTOR_ENVELOPE_TYPE: String = "__knode.ipc.descriptor__"
        const val HEADER_HANDLE_KIND: String = "__kind"
    }
}
