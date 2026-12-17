@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import platform.posix.F_OK
import platform.posix.S_IRWXU
import platform.posix.access
import platform.posix.getenv
import platform.posix.getpid
import platform.posix.lstat
import platform.posix.mkdir
import platform.posix.rmdir
import platform.posix.stat
import kotlin.random.Random
import kotlin.time.TimeSource

@JestSuite
val macosUnixSocketIpcSuite = jestSuite("MacosUnixSocketIpc") {
    describe("macOS AF_UNIX, libxpc anonymous endpoint, SCM_RIGHTS, and POSIX SHM") {
        it("shortens long paths, enforces 0600 sockets, and runs libxpc Mach endpoints") {
            val tempDir = createMacosTempDir("knode-macos-ipc-${"seg-".repeat(20)}")
            try {
                expect(tempDir.encodeToByteArray().size).toBeGreaterThan(96)
                val server = IpcServer()
                val channelName = "macos-ch-${getpid()}-${Random.nextInt(100_000, 999_999)}"
                val addr = server.bindAsync(channelName, tempDir) { conn ->
                    try {
                        val req = conn.receivePacket(timeoutMs = 3_000)
                        if (req != null) {
                            conn.sendPacket(
                                IpcPacket(
                                    id = req.id + 1L,
                                    type = "macos-ack",
                                    payload = req.payload,
                                    replyToId = req.id
                                )
                            )
                        }
                    } finally {
                        conn.close()
                    }
                }
                expect(addr.transportKind).toBe(IpcChannelAddress.TRANSPORT_UNIX_SOCKET)
                expect(addr.endpointAddress.encodeToByteArray().size).toBeLessThanOrEqual(96)
                expect(readMacosPermissions(addr.endpointAddress)).toBe(0x180)

                val competing = IpcServer()
                expect(competing.start(channelName, tempDir) {}).toBe(false)
                competing.close()

                try {
                    val client = IpcClient.connectAsync(addr, timeoutMs = 2_000)
                    expect(client).toBeNotNull()
                    try {
                        val payload = ByteArray(1_050_000) { ((it * 7) and 0xFF).toByte() }
                        val reply = client!!.requestPacketAsync(
                            IpcPacket(id = 21L, type = "blob", payload = BinaryValue.ofBytes(payload)),
                            timeoutMs = 5_000
                        )
                        expect(reply).toBeNotNull()
                        expect(reply!!.replyToId).toBe(21L)
                        expect(reply.payload.bytesOrNull()).toEqual(payload)
                    } finally {
                        client?.closeAsync()
                    }
                } finally {
                    server.closeAsync()
                }
                expect(access(addr.endpointAddress, F_OK) != 0).toBe(true)
                expect(IpcClient.connect(addr, timeoutMs = 200)).toBeNull()

                val xpcPair = MacosXpcListenerSupport.startAnonymousListener { serverConn ->
                    val req = serverConn.receivePacket(timeoutMs = 3_000)
                    if (req != null) {
                        serverConn.sendPacket(
                            IpcPacket(
                                id = req.id + 1L,
                                type = "xpc-ack",
                                payload = req.payload,
                                replyToId = req.id
                            )
                        )
                    }
                    serverConn.close()
                }
                expect(xpcPair).toBeNotNull()
                val (listenerHandle, endpoint) = xpcPair!!
                try {
                    val xpcClient = MacosXpcListenerSupport.connectAnonymousEndpoint(endpoint)
                    expect(xpcClient).toBeNotNull()
                    try {
                        val reply = xpcClient!!.requestPacketAsync(
                            IpcPacket(id = 55L, type = "xpc-ping", payload = BinaryValue.ofString("hello-xpc")),
                            timeoutMs = 3_000
                        )
                        expect(reply).toBeNotNull()
                        expect(reply!!.replyToId).toBe(55L)
                        expect(reply.payload.asString()).toBe("hello-xpc")
                    } finally {
                        xpcClient?.closeAsync()
                    }
                } finally {
                    listenerHandle.close()
                }
            } finally {
                rmdir(tempDir)
            }
        }

        it("passes FDs via SCM_RIGHTS and transfers packets over POSIX SHM rings") {
            val shmName = "mac-shm-${getpid()}-${Random.nextInt(1000, 9999)}"
            val producer = IpcSharedMemoryRing.create(shmName, capacityBytes = 512, unlinkOnClose = true)
            val tempDir = createMacosTempDir("knode-mac-fd")
            val server = IpcServer()
            try {
                val addr = server.bindAsync("mac-scm-${getpid()}", tempDir) { conn ->
                    try {
                        expect(conn.supportsDescriptorPassing).toBe(true)
                        conn.sendDescriptor(
                            producer.descriptorHandle!!,
                            IpcPacket(id = 99L, type = "mac-fd-grant", payload = BinaryValue.ofString("shm"))
                        )
                        conn.receivePacket(timeoutMs = 4_000)
                    } finally {
                        conn.close()
                    }
                }

                val pkt = IpcPacket(id = 404L, type = "mac-shm-msg", payload = BinaryValue.ofString("darwin-shm"))
                expect(producer.tryWritePacket(pkt)).toBe(true)

                val client = IpcClient.connectAsync(addr, timeoutMs = 3_000)
                expect(client).toBeNotNull()
                try {
                    val got = client!!.receiveDescriptor(timeoutMs = 3_000)
                    expect(got).toBeNotNull()
                    val (passedFd, meta) = got!!
                    expect(meta?.type).toBe("mac-fd-grant")
                    val mapped = IpcSharedMemoryRing.openDescriptor(passedFd, capacityBytes = 512)
                    try {
                        expect(mapped.tryReadPacket()).toEqual(pkt)
                    } finally {
                        mapped.close()
                        passedFd.close()
                    }
                    client.sendPacket(IpcPacket(id = 100L, type = "done", replyToId = 99L))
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
            val tempDir = createMacosTempDir("knode-mac-unblock")
            val server = IpcServer()
            val serverConnDeferred = CompletableDeferred<IpcConnection>()
            val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val addr = server.bindAsync("mac-unblock-${getpid()}-${Random.nextInt(1000, 9999)}", tempDir) { conn ->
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

private fun readMacosPermissions(path: String): Int? = memScoped {
    val st = alloc<stat>()
    if (lstat(path, st.ptr) != 0) return@memScoped null
    st.st_mode.toInt() and 0x1FF
}

private fun createMacosTempDir(prefix: String): String {
    val base = getenv("TMPDIR")?.toKString()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: "/tmp"
    val path = "$base/$prefix-${getpid()}-${Random.nextInt(100_000, 999_999)}"
    mkdir(path, S_IRWXU.convert())
    return path
}
