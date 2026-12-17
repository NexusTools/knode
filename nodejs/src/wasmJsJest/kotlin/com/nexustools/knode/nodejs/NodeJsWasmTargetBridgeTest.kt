@file:OptIn(ExperimentalWasmJsInterop::class, KNodeInternalNativeSpi::class)

package com.nexustools.knode.nodejs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@JsFun("(u8, i) => u8[i] | 0")
private external fun testReadJsByte(u8: JsAny, i: Int): Int

@JestSuite("NodeJsWasmTargetBridge")
val nodeJsWasmTargetBridgeSuite = jestSuite("NodeJsWasmTargetBridge") {
    describe("NodeJsWasmTargetBridge") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("roundTripsAll256BytesViaLatin1BulkBridgeAndIsolatesLazyJsHandleMutations") {
            val all256 = ByteArray(256) { i -> i.toByte() }
            val jsBuf = bytesToJsView(all256, 0, 256)
            for (i in 0 until 256) {
                expect(testReadJsByte(jsBuf, i)).toBe(i)
            }

            val lazyBuf = jsViewToKBuffer(jsBuf)
            expect(lazyBuf.length).toBe(256)
            expect(lazyBuf.rawJsHandleOrNull() != null).toBe(true)

            // Unmaterialized 0-copy JS<->JS pass-through preserves exact JS reference
            val passedThrough = kBufferToJsView(lazyBuf)
            expect(testReadJsByte(passedThrough, 255)).toBe(255)

            // Subarray view preserves slice without mutating original
            val sliceView = kBufferToJsView(lazyBuf.subarray(200, 256))
            expect(testReadJsByte(sliceView, 0)).toBe(200)
            expect(testReadJsByte(sliceView, 55)).toBe(255)

            // Mutate Kotlin buffer -> materializes copy & leaves JS Buffer intact
            lazyBuf[0] = 0x5A.toByte()
            lazyBuf[255] = 0x33.toByte()
            expect(lazyBuf.rawJsHandleOrNull()).toBeNull()
            expect(lazyBuf[0]).toBe(0x5A.toByte())
            expect(lazyBuf[255]).toBe(0x33.toByte())
            expect(testReadJsByte(jsBuf, 0)).toBe(0)
            expect(testReadJsByte(jsBuf, 255)).toBe(255)

            // Re-encoding mutated Kotlin buffer sends updated bytes back to JS
            val reEncoded = kBufferToJsView(lazyBuf)
            expect(testReadJsByte(reEncoded, 0)).toBe(0x5A)
            expect(testReadJsByte(reEncoded, 255)).toBe(0x33)
        }

        it("exercisesCompoundJsFunHelpersAndZeroCopyFsZlibCryptoPipeline") {
            val cpus = osCpusFast(nodeOsRaw())
            expect(cpus.isNotEmpty()).toBe(true)
            expect(cpus[0].times.user >= 0L).toBe(true)

            val tmpDir = KNode.fs.mkdtempSync(KNode.path.join(KNode.os.tmpdir(), "knode-wasm-pipe-"))
            try {
                val srcFile = KNode.path.join(tmpDir, "payload.bin")
                val gzFile = KNode.path.join(tmpDir, "payload.bin.gz")
                val orig = KNodeBuffer.wrap(ByteArray(256) { it.toByte() })
                KNode.fs.writeFileSync(srcFile, orig)

                // Stat compound helper
                val st = fsStatSyncFast(nodeFsRaw(), srcFile)
                expect(st.isFile).toBe(true)
                expect(st.size).toBe(256L)
                expect(fsLstatSyncFast(nodeFsRaw(), srcFile).isFile).toBe(true)

                // 0-copy pipeline: fs.readFileSync -> zlib.gzipSync -> crypto.createHash -> fs.writeFileSync
                val lazyRead = KNode.fs.readFileSync(srcFile)
                expect(lazyRead.rawJsHandleOrNull() != null).toBe(true)
                val compressed = KNode.zlib.gzipSync(lazyRead)
                expect(compressed.rawJsHandleOrNull() != null).toBe(true)
                KNode.fs.writeFileSync(gzFile, compressed)
                val readCompressed = KNode.fs.readFileSync(gzFile)
                val decompressed = KNode.zlib.gunzipSync(readCompressed)
                val expectedHex = KNode.crypto.createHash("sha256").update(orig).digest(KNodeBufferEncoding.HEX)
                val actualHex = KNode.crypto.createHash("sha256").update(decompressed).digest(KNodeBufferEncoding.HEX)
                expect(actualHex).toBe(expectedHex)
            } finally {
                KNode.fs.rmSync(tmpDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
