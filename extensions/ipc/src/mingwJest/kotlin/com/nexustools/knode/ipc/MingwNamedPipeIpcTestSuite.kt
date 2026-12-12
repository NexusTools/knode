@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect
import kotlinx.cinterop.toKString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeout
import platform.posix.getenv
import platform.windows.CreateDirectoryW
import platform.windows.GetCurrentProcessId
import platform.windows.RemoveDirectoryW
import kotlin.random.Random

@JestSuite
val mingwNamedPipeIpcSuite = jestSuite("MingwNamedPipeIpc") {
    describe("Win32 Named Pipes, DuplicateHandle, and CreateFileMappingW SHM") {
        it("enforces user SID DACLs, competing-instance protection, and concurrent >1MB clients") {
            var nonNullSa = false
            val saResult = WindowsNamedPipeSecurity.withCurrentUserPipeSecurityAttributes { saPtr ->
                nonNullSa = saPtr != null
                99
            }
            expect(saResult).toBe(99)
            expect(nonNullSa).toBe(true)

            val tempDir = createMingwTempDir("knode-mingw-pipe")
            val channelName = "mingw-pipe-${GetCurrentProcessId()}-${Random.nextInt(100_000, 999_999)}"
            val server = IpcServer()
            val competing = IpcServer()
            try {
                val addr = server.bindAsync(channelName, tempDir) { conn ->
                    try {
                        while (!conn.isClosed) {
                            val req = conn.receivePacket(timeoutMs = 250) ?: continue
                            conn.sendPacket(
                                IpcPacket(
                                    id = req.id + 1L,
                                    type = "mingw-ack",
                                    payload = req.payload,
                                    replyToId = req.id
                                )
                            )
                        }
                    } finally {
                        conn.close()
                    }
                }
                expect(addr.transportKind).toBe(IpcChannelAddress.TRANSPORT_WINDOWS_NAMED_PIPE)
                expect(addr.endpointAddress.startsWith("\\\\.\\pipe\\knode.")).toBe(true)
                expect(competing.start(channelName, tempDir) {}).toBe(false)

                val replies = withTimeout(8_000L) {
                    (1..4).map { idx ->
                        async(Dispatchers.IO) {
                            val client = IpcClient.connectAsync(addr, timeoutMs = 4_000)
                            expect(client).toBeNotNull()
                            try {
                                val blob = if (idx == 1) {
                                    ByteArray(1_150_000) { ((it * 29) and 0xFF).toByte() }
                                } else {
                                    "win-$idx".encodeToByteArray()
                                }
                                val resp = client!!.requestPacketAsync(
                                    IpcPacket(
                                        id = idx.toLong(),
                                        type = "win-req",
                                        payload = BinaryValue.ofBytes(blob)
                                    ),
                                    timeoutMs = 5_000
                                )
                                expect(resp).toBeNotNull()
                                expect(resp!!.replyToId).toBe(idx.toLong())
                                expect(resp.payload.bytesOrNull()).toEqual(blob)
                                idx
                            } finally {
                                client?.closeAsync()
                            }
                        }
                    }.awaitAll()
                }
                expect(replies).toEqual(listOf(1, 2, 3, 4))

                server.closeAsync()
                expect(IpcClient.connect(addr, timeoutMs = 200)).toBeNull()
            } finally {
                competing.close()
                server.close()
                RemoveDirectoryW(tempDir)
            }
        }

        it("transfers Win32 handles via DuplicateHandle and maps shared memory rings") {
            val shmName = "mingw-shm-${GetCurrentProcessId()}-${Random.nextInt(1000, 9999)}"
            val producer = IpcSharedMemoryRing.create(shmName, capacityBytes = 512, unlinkOnClose = true)
            val consumerByName = IpcSharedMemoryRing.open(shmName, capacityBytes = 512)
            try {
                for (i in 1..16) {
                    val pkt = IpcPacket(id = i.toLong(), type = "win-shm", payload = BinaryValue.ofInt32(i * 11))
                    expect(producer.tryWritePacket(pkt)).toBe(true)
                    expect(consumerByName.tryReadPacket()).toEqual(pkt)
                }
            } finally {
                consumerByName.close()
            }

            // DuplicateHandle handle passing over Win32 Named Pipe
            val server = IpcServer()
            val channelName = "mingw-dup-${GetCurrentProcessId()}-${Random.nextInt(100_000, 999_999)}"
            try {
                val addr = server.bindAsync(channelName) { conn ->
                    try {
                        expect(conn.supportsDescriptorPassing).toBe(true)
                        val desc = producer.descriptorHandle!!
                        val meta = IpcPacket(id = 77L, type = "shm-grant", payload = BinaryValue.ofString("ok"))
                        conn.sendDescriptor(desc, meta)
                        conn.receivePacket(timeoutMs = 4_000)
                    } finally {
                        conn.close()
                    }
                }
                val client = IpcClient.connectAsync(addr, timeoutMs = 4_000)
                expect(client).toBeNotNull()
                try {
                    val grantPkt = IpcPacket(id = 500L, type = "shm-via-dup", payload = BinaryValue.ofString("hello-dup"))
                    expect(producer.tryWritePacket(grantPkt)).toBe(true)

                    val received = client!!.receiveDescriptor(timeoutMs = 4_000)
                    expect(received).toBeNotNull()
                    val (dupHandle, meta) = received!!
                    expect(meta?.type).toBe("shm-grant")

                    val consumerByHandle = IpcSharedMemoryRing.openDescriptor(dupHandle, capacityBytes = 512)
                    try {
                        expect(consumerByHandle.tryReadPacket()).toEqual(grantPkt)
                    } finally {
                        consumerByHandle.close()
                        dupHandle.close()
                    }
                    client.sendPacket(IpcPacket(id = 78L, type = "done", replyToId = 77L))
                } finally {
                    client?.closeAsync()
                }
            } finally {
                server.closeAsync()
                producer.close()
            }
        }
    }
}

private fun createMingwTempDir(prefix: String): String {
    val base = getenv("TEMP")?.toKString()?.trimEnd('\\', '/')?.takeIf { it.isNotEmpty() } ?: "."
    val dir = "$base\\$prefix-${GetCurrentProcessId()}-${Random.nextInt(100_000, 999_999)}"
    CreateDirectoryW(dir, null)
    return dir
}
