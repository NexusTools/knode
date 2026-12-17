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
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.unsafeCast

@JestSuite("NodeJsJsTargetBridge")
val nodeJsJsTargetBridgeSuite = jestSuite("NodeJsJsTargetBridge") {
    describe("NodeJsJsTargetBridge") {
        beforeEach {
            KNodeModuleRegistry.clear()
            KNodeNodeJsRuntime.install()
        }

        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("usesZeroAllocUint8ArrayViewsAndInPlaceFsReadSync") {
            val raw = ByteArray(16) { it.toByte() }
            val fullBuf = KNodeBuffer.wrap(raw)
            val fullView = kBufferToJsView(fullBuf).unsafeCast<Uint8Array>()
            val baseI8 = raw.unsafeCast<Int8Array>()
            expect(fullView.buffer === baseI8.buffer).toBe(true)
            expect(fullView.byteOffset).toBe(baseI8.byteOffset)
            expect(fullView.byteLength).toBe(16)

            val subBuf = fullBuf.subarray(4, 12)
            val subView = kBufferToJsView(subBuf).unsafeCast<Uint8Array>()
            expect(subView.buffer === baseI8.buffer).toBe(true)
            expect(subView.byteOffset).toBe(baseI8.byteOffset + 4)
            expect(subView.byteLength).toBe(8)

            // In-place allocReadTargetView aliases buffer.backing directly
            val dst = KNodeBuffer.alloc(16)
            val readView = allocReadTargetView(dst, 2, 6).unsafeCast<Uint8Array>()
            val dstI8 = dst.backing.unsafeCast<Int8Array>()
            expect(readView.buffer === dstI8.buffer).toBe(true)
            expect(readView.byteOffset).toBe(dstI8.byteOffset + 2)
            expect(readView.byteLength).toBe(6)

            // Verify real fs.readSync writes directly into dst without temp ByteArray copy
            val tmpDir = KNode.fs.mkdtempSync(KNode.path.join(KNode.os.tmpdir(), "knode-js-zero-"))
            try {
                val file = KNode.path.join(tmpDir, "bin.dat")
                KNode.fs.writeFileSync(file, KNodeBuffer.from("0123456789"))
                val fd = KNode.fs.openSync(file, "r")
                try {
                    val n = KNode.fs.readSync(fd, dst, 3, 5, 2L)
                    expect(n).toBe(5)
                    expect(dst.toString(KNodeBufferEncoding.UTF8, start = 3, end = 8)).toBe("23456")
                } finally {
                    KNode.fs.closeSync(fd)
                }
            } finally {
                KNode.fs.rmSync(tmpDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }

        it("preservesCopyOnMutateIsolationForJsWrappedBuffers") {
            val jsU8 = Uint8Array(4)
            val d: dynamic = jsU8
            d[0] = 0x10; d[1] = 0x20; d[2] = 0x30; d[3] = 0x40
            val wrapped = jsViewToKBuffer(jsU8.unsafeCast<kotlin.js.JsAny>())
            expect(wrapped.rawJsHandleOrNull() === jsU8).toBe(true)
            wrapped[0] = 0x7F.toByte()
            expect(wrapped.rawJsHandleOrNull()).toBeNull()
            expect(wrapped[0]).toBe(0x7F.toByte())
            expect(jsU8[0]).toBe(0x10.toByte())
        }
    }
}
