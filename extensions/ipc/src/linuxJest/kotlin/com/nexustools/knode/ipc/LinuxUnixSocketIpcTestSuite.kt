@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import platform.posix.AF_UNIX
import platform.posix.F_OK
import platform.posix.SOCK_CLOEXEC
import platform.posix.SOCK_STREAM
import platform.posix.S_IRWXU
import platform.posix.access
import platform.posix.bind
import platform.posix.close
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.lstat
import platform.posix.mkdir
import platform.posix.rmdir
import platform.posix.sockaddr
import platform.posix.socket
import platform.posix.stat
import kotlin.random.Random
import kotlin.time.TimeSource

@JestSuite
val linuxUnixSocketIpcSuite = jestSuite("LinuxUnixSocketIpc") {
    describe("Linux AF_UNIX, SO_PEERCRED, SCM_RIGHTS, and SHM rings") {
        it("enforces 0700/0600 permissions, peer credentials, stale recovery, and >1MB payloads") {
            val tempDir = createLinuxTempDir("knode-lnx-ipc")
            val channelName = "linux-ch-${getpid()}-${Random.nextInt(100_000, 999_999)}"
            val resolved = IpcChannelAddress.resolveDesktopEndpoint(channelName, tempDir, "linux")
            expect(resolved.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
            val socketPath = resolved.endpointAddress

            try {
                expect(LinuxUnixSocketAddressHelper.ensureSecureParentDir(socketPath)).toBe(true)
                val staleFd = socket(AF_UNIX, SOCK_STREAM or SOCK_CLOEXEC, 0)
                expect(staleFd >= 0).toBe(true)
                val staleSun = LinuxUnixSocketAddressHelper.buildSockaddrUn(socketPath)
                expect(staleSun).toBeNotNull()
                val boundStale = staleSun!!.usePinned { pinned ->
                    bind(
                        staleFd,
                        pinned.addressOf(0).reinterpret<sockaddr>(),
                        LinuxUnixSocketAddressHelper.sockaddrUnLength(socketPath).convert()
                    ) == 0
                }
                close(staleFd)
                expect(boundStale).toBe(true)
                expect(access(socketPath, F_OK)).toBe(0)

                val server = IpcServer()
                val competing = IpcServer()
                try {
                    val addr = server.bindAsync(channelName, tempDir) { conn ->
                        try {
                            val req = conn.receivePacket(timeoutMs = 3_000)
                            if (req != null) {
                                conn.sendPacket(
                                    IpcPacket(
                                        id = req.id + 1L,
                                        type = "linux-ack",
                                        payload = req.payload,
                                        replyToId = req.id
                                    )
                                )
                            }
                        } finally {
                            conn.close()
                        }
                    }
                    expect(readPosixPermissions(tempDir)).toBe(0x1C0)
                    expect(readPosixPermissions(socketPath)).toBe(0x180)
                    expect(competing.start(channelName, tempDir) {}).toBe(false)

                    val client = IpcClient.connectAsync(addr, timeoutMs = 2_000)
                    expect(client).toBeNotNull()
                    try {
                        val payload = ByteArray(1_100_000) { ((it * 19) and 0xFF).toByte() }
                        val reply = client!!.requestPacketAsync(
                            IpcPacket(
                                id = 11L,
                                type = "blob",
                                payload = BinaryValue.ofBytes(payload)
                            ),
                            timeoutMs = 5_000
                        )
                        expect(reply).toBeNotNull()
                        expect(reply!!.replyToId).toBe(11L)
                        expect(reply.payload.bytesOrNull()).toEqual(payload)
                    } finally {
                        client?.closeAsync()
                    }
                } finally {
                    competing.close()
                    server.closeAsync()
                }
                expect(access(socketPath, F_OK) != 0).toBe(true)
                expect(IpcClient.connect(resolved, timeoutMs = 200)).toBeNull()
            } finally {
                rmdir(tempDir)
            }
        }

        it("passes FDs via SCM_RIGHTS and transfers messages over POSIX/memfd SHM rings") {
            val shmName = "lnx-shm-${getpid()}-${Random.nextInt(1000, 9999)}"
            val producer = IpcSharedMemoryRing.create(shmName, capacityBytes = 512, unlinkOnClose = true)
            val tempDir = createLinuxTempDir("knode-lnx-fd")
            val server = IpcServer()
            try {
                val addr = server.bindAsync("scm-rights-${getpid()}", tempDir) { conn ->
                    try {
                        expect(conn.supportsDescriptorPassing).toBe(true)
                        val desc = producer.descriptorHandle!!
                        val meta = IpcPacket(id = 88L, type = "fd-grant", payload = BinaryValue.ofString("shm"))
                        conn.sendDescriptor(desc, meta)
                        conn.receivePacket(timeoutMs = 4_000)
                    } finally {
                        conn.close()
                    }
                }

                val pkt = IpcPacket(id = 301L, type = "scm-msg", payload = BinaryValue.ofString("via-scm-rights"))
                expect(producer.tryWritePacket(pkt)).toBe(true)

                val client = IpcClient.connectAsync(addr, timeoutMs = 3_000)
                expect(client).toBeNotNull()
                try {
                    val got = client!!.receiveDescriptor(timeoutMs = 3_000)
                    expect(got).toBeNotNull()
                    val (passedFd, meta) = got!!
                    expect(meta?.type).toBe("fd-grant")
                    expect(passedFd.kind).toBe(IpcDescriptorHandle.Kind.POSIX_FD)
                    expect(passedFd.isValid).toBe(true)

                    val mappedRing = IpcSharedMemoryRing.openDescriptor(passedFd, capacityBytes = 512)
                    try {
                        expect(mappedRing.tryReadPacket()).toEqual(pkt)
                    } finally {
                        mappedRing.close()
                        passedFd.close()
                    }
                    client.sendPacket(IpcPacket(id = 89L, type = "done", replyToId = 88L))
                } finally {
                    client?.closeAsync()
                }
            } finally {
                server.closeAsync()
                producer.close()
                rmdir(tempDir)
            }
        }

        it("unblocks infinite receivePacket on close from another thread and closes idle accept cleanly") {
            val tempDir = createLinuxTempDir("knode-lnx-unblock")
            val server = IpcServer()
            val serverConnDeferred = CompletableDeferred<IpcConnection>()
            val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val addr = server.bindAsync("lnx-unblock-${getpid()}-${Random.nextInt(1000, 9999)}", tempDir) { conn ->
                    serverConnDeferred.complete(conn)
                }
                val client = IpcClient.connectAsync(addr, timeoutMs = 2_000)
                expect(client).toBeNotNull()
                val conn = client!!
                val serverConn = withTimeout(2_000L) { serverConnDeferred.await() }
                try {
                    val readerDone = CompletableDeferred<IpcPacket?>()
                    val readerJob = ioScope.launch {
                        readerDone.complete(conn.receivePacket(timeoutMs = -1))
                    }
                    delay(40L)
                    val closeMark = TimeSource.Monotonic.markNow()
                    conn.close()
                    val received = withTimeout(2_000L) { readerDone.await() }
                    expect(received).toBeNull()
                    expect(closeMark.elapsedNow().inWholeMilliseconds).toBeLessThan(1_000L)
                    readerJob.join()
                } finally {
                    serverConn.close()
                    conn.close()
                }

                val serverCloseMark = TimeSource.Monotonic.markNow()
                server.closeAsync()
                expect(serverCloseMark.elapsedNow().inWholeMilliseconds).toBeLessThan(1_000L)
                expect(server.isRunning).toBe(false)
            } finally {
                ioScope.cancel()
                server.closeAsync()
                rmdir(tempDir)
            }
        }
    }
}

private fun readPosixPermissions(path: String): Int? = memScoped {
    val st = alloc<stat>()
    if (lstat(path, st.ptr) != 0) return@memScoped null
    st.st_mode.toInt() and 0x1FF
}

private fun createLinuxTempDir(prefix: String): String {
    val base = getenv("TMPDIR")?.toKString()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: "/tmp"
    val path = "$base/$prefix-${getpid()}-${Random.nextInt(100_000, 999_999)}"
    mkdir(path, S_IRWXU.convert())
    return path
}
