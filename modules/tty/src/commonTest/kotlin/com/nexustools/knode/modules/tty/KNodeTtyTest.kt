package com.nexustools.knode.modules.tty

import com.nexustools.knode.KNode
import com.nexustools.knode.events.KNodeEventEmitter
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KNodeTtyTest {
    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun ttyDetectionWindowSizeColorDepthAndStreamsWork() {
        val ttyNegative = try {
            KNodeTty.isatty(-1)
        } catch (err: KNodeModuleNotEnabledException) {
            assertEquals(KNodeModuleId.TTY, err.moduleId)
            return
        }
        assertFalse(ttyNegative)

        val readStream = KNodeTty.createReadStream(0)
        assertFalse(readStream.isRaw)
        readStream.dispose()

        val writeStream = KNodeTty.createWriteStream(1)
        assertTrue(writeStream.columns > 0)
        assertTrue(writeStream.rows > 0)
        assertTrue(writeStream.getColorDepth() >= 1)
        assertTrue(writeStream.hasColors(2))

        var resized = false
        val resizeHandle = writeStream.onResize { resized = true }
        (writeStream as KNodeEventEmitter).emit("resize")
        assertTrue(resized)
        resizeHandle.dispose()
        writeStream.dispose()

        KNodeModuleRegistry.registerProvider(KNodeTtyModuleProvider)
        assertSame(KNodeTty, KNode.tty)
        assertTrue(KNode.isModuleLoaded(KNodeModuleId.TTY))
    }
}
