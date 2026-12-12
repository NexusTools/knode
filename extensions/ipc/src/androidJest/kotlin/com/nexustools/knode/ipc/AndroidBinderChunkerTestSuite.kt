package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect

@JestSuite
val androidBinderChunkerSuite = jestSuite("AndroidBinderChunkAssembler") {
    describe("Android chunking protocol and transfer assembler") {
        it("exposes expected Binder parcel thresholds and fails fast on desktop IpcServer/IpcClient") {
            expect(AndroidServiceIpcProtocol.MAX_DIRECT_PARCEL_BYTES).toBe(240 * 1024)
            expect(IpcExtension.isSupported).toBe(false)
            expect(IpcExtension.backendName).toBe("Android")
            IpcExtension.registerProviders()

            val server = IpcServer()
            expect {
                server.start(channelName = "android-ipc-stub") {}
            }.toThrow(KNodeUnsupportedCapabilityException::class)
            expect(server.isRunning).toBe(false)
            expect(server.address).toBeNull()
            server.close()

            expect {
                IpcClient.connect(
                    IpcChannelAddress(
                        transportKind = IpcChannelAddress.TRANSPORT_UNIX_SOCKET,
                        endpointAddress = "/data/local/tmp/unused.sock"
                    )
                )
            }.toThrow(KNodeUnsupportedCapabilityException::class)
        }

        it("splits and reassembles >240 KB payloads cleanly") {
            var fakeClockMs = 1_000L
            val assembler = AndroidBinderChunkAssembler(
                maxPacketBytes = 2 * 1024 * 1024,
                chunkSizeBytes = AndroidServiceIpcProtocol.MAX_DIRECT_PARCEL_BYTES
            ).apply {
                clockMs = { fakeClockMs }
                staleTransferTtlMs = 5_000L
            }

            val largePayload = ByteArray(1_200_000) { ((it * 7 + 3) and 0xFF).toByte() }
            val chunks = assembler.split(largePayload)
            expect(chunks.size).toBeGreaterThan(4)

            expect(assembler.begin(transferId = 101L, totalBytes = largePayload.size, chunkCount = chunks.size)).toBe(true)
            expect(assembler.begin(transferId = 101L, totalBytes = largePayload.size, chunkCount = chunks.size)).toBe(false)
            for (i in chunks.indices) {
                expect(assembler.append(transferId = 101L, chunkIndex = i, chunkData = chunks[i])).toBe(true)
            }
            val reassembled = assembler.finish(101L)
            expect(reassembled).toEqual(largePayload)
            expect(assembler.activeTransferCount()).toBe(0)
        }

        it("rejects out-of-order chunks, oversize splits, and expires stale transfers") {
            var fakeClockMs = 10_000L
            val assembler = AndroidBinderChunkAssembler(
                maxPacketBytes = 1024,
                chunkSizeBytes = 256
            ).apply {
                clockMs = { fakeClockMs }
                staleTransferTtlMs = 500L
            }

            expect { assembler.split(ByteArray(0)) }.toThrow()
            expect { assembler.split(ByteArray(2048)) }.toThrow()

            expect(assembler.begin(transferId = 201L, totalBytes = 512, chunkCount = 2)).toBe(true)
            // Wrong index (expected 0, got 1)
            expect(assembler.append(transferId = 201L, chunkIndex = 1, chunkData = ByteArray(256))).toBe(false)
            expect(assembler.finish(201L)).toBeNull()

            // Stale transfer expiry
            expect(assembler.begin(transferId = 202L, totalBytes = 512, chunkCount = 2)).toBe(true)
            expect(assembler.append(transferId = 202L, chunkIndex = 0, chunkData = ByteArray(256))).toBe(true)
            fakeClockMs += 600L
            expect(assembler.expireStaleTransfers()).toBe(1)
            expect(assembler.finish(202L)).toBeNull()
        }
    }
}
