package com.nexustools.knode.modules.tty

import com.nexustools.knode.KNode
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("KNodeTty")
val knodeTtySuite = jestSuite("KNodeTty") {
    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("KNodeTty") {
        it("ttyDetectionWindowSizeColorDepthAndStreamsWork") {
            val ttyNegative = try {
                KNodeTty.isatty(-1)
            } catch (err: KNodeModuleNotEnabledException) {
                expect(err.moduleId).toBe(KNodeModuleId.TTY)
                return@it
            }
            expect(ttyNegative).toBe(false)

            val readStream = KNodeTty.createReadStream(0)
            expect(readStream.isRaw).toBe(false)
            readStream.dispose()

            val writeStream = KNodeTty.createWriteStream(1)
            expect(writeStream.columns > 0).toBe(true)
            expect(writeStream.rows > 0).toBe(true)
            expect(writeStream.getColorDepth() >= 1).toBe(true)
            expect(writeStream.hasColors(2)).toBe(true)

            var resized = false
            val resizeHandle = writeStream.onResize { resized = true }
            (writeStream as KNodeEventEmitter).emit("resize")
            expect(resized).toBe(true)
            resizeHandle.dispose()
            writeStream.dispose()

            KNodeModuleRegistry.registerProvider(KNodeTtyModuleProvider)
            expect(KNode.tty).toBe(KNodeTty)
            expect(KNode.isModuleLoaded(KNodeModuleId.TTY)).toBe(true)
        }
    }
}
