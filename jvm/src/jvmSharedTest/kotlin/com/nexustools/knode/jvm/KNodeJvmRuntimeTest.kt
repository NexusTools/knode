package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class KNodeJvmRuntimeTest {
    @Test
    fun runtimeInstallsBackendAndExecutesLoopWithNioWakeup() {
        KNodeJvmRuntime.install()
        assertTrue(KNodeJvmRuntime.isInstalled)
        assertTrue(KNodeProcess.pid > 0)
        assertTrue(KNodeProcess.cwd().isNotEmpty())
        assertTrue(KNodeProcess.hrtimeNanos() > 0L)
        assertTrue(KNodeProcess.memoryUsage().heapTotal > 0L)

        KNodeProcess.env["KNODE_TEST_VAR"] = "jvm_ok"
        assertEquals("jvm_ok", KNodeProcess.env["KNODE_TEST_VAR"])
        KNodeProcess.env.remove("KNODE_TEST_VAR")

        assertFailsWith<KNodeSystemException> {
            KNodeProcess.chdir("nonexistent_dir_xyz_123456")
        }

        val hook = KNodeJvmEventLoopHook()
        try {
            val loop = KNodeEventLoop(hook = hook)
            var fired = false
            loop.withCurrent {
                loop.setTimeout(5L) {
                    fired = true
                    loop.stop(0)
                }
            }
            assertEquals(0, loop.run())
            assertTrue(fired)
        } finally {
            hook.close()
        }
    }

    @Test
    fun ioSupportHandlesBuffersPipesAndReflectiveCapabilitiesHonestly() {
        val raw = "hello-knode-nio".encodeToByteArray()
        val knodeBuf = KNodeBuffer.from(raw)
        val nioBuf = KNodeJvmIoSupport.toNioByteBuffer(knodeBuf)
        val roundTrip = KNodeJvmIoSupport.fromNioByteBuffer(nioBuf)
        assertContentEquals(raw, roundTrip.toByteArray())

        val pipe = KNodeJvmIoSupport.openPipe()
        try {
            val written = KNodeJvmIoSupport.writeFully(pipe.sink(), knodeBuf)
            assertEquals(raw.size, written)
            val read = KNodeJvmIoSupport.readFully(pipe.source(), raw.size)
            assertContentEquals(raw, read.toByteArray())
        } finally {
            pipe.sink().close()
            pipe.source().close()
        }

        if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
            val addr = KNodeJvmIoSupport.createUnixDomainSocketAddress("/tmp/knode-test.sock")
            assertNotNull(addr)
        } else {
            assertFailsWith<KNodeUnsupportedCapabilityException> {
                KNodeJvmIoSupport.createUnixDomainSocketAddress("/tmp/knode-test.sock")
            }
        }

        if (KNodeJvmIoSupport.isFfmSupported()) {
            val lookup = KNodeJvmIoSupport.openFfmLookup()
            assertNotNull(lookup.linker)
        } else {
            assertFailsWith<KNodeUnsupportedCapabilityException> {
                KNodeJvmIoSupport.openFfmLookup()
            }
        }
    }
}
