package com.nexustools.knode.jvm

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("KNodeJvmRuntime")
val knodeJvmRuntimeSuite = jestSuite("KNodeJvmRuntime") {
    describe("KNodeJvmRuntime") {
        it("runtimeInstallsBackendAndExecutesLoopWithNioWakeup") {
            val prevLazy = com.nexustools.knode.runtime.KNodeModuleRegistry.lazyDynamicLoadingEnabled
            try {
                KNodeJvmRuntime.install(lazyDynamicLoading = true)
                expect(KNodeJvmRuntime.isInstalled).toBe(true)
                expect(com.nexustools.knode.runtime.KNodeModuleRegistry.lazyDynamicLoadingEnabled).toBe(true)
                val dedicated = KNodeJvmRuntime.createEventLoop()
                expect(dedicated.hook).toBe(KNodeJvmRuntime.eventLoopHook)
            } finally {
                com.nexustools.knode.runtime.KNodeModuleRegistry.lazyDynamicLoadingEnabled = prevLazy
            }
            KNodeJvmRuntime.install()
            expect(KNodeJvmRuntime.isInstalled).toBe(true)
            expect(KNodeProcess.pid).toBeGreaterThan(0)
            expect(KNodeProcess.cwd().isNotEmpty()).toBe(true)
            expect(KNodeProcess.hrtimeNanos()).toBeGreaterThan(0L)
            expect(KNodeProcess.memoryUsage().heapTotal).toBeGreaterThan(0L)

            KNodeProcess.env["KNODE_TEST_VAR"] = "jvm_ok"
            expect(KNodeProcess.env["KNODE_TEST_VAR"]).toBe("jvm_ok")
            KNodeProcess.env.remove("KNODE_TEST_VAR")

            expect {
                KNodeProcess.chdir("nonexistent_dir_xyz_123456")
            }.toThrow(KNodeSystemException::class)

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
                expect(loop.run()).toBe(0)
                expect(fired).toBe(true)
            } finally {
                hook.close()
            }
        }

        it("ioSupportHandlesBuffersPipesAndReflectiveCapabilitiesHonestly") {
            val raw = "hello-knode-nio".encodeToByteArray()
            val knodeBuf = KNodeBuffer.from(raw)
            val nioBuf = KNodeJvmIoSupport.toNioByteBuffer(knodeBuf)
            val roundTrip = KNodeJvmIoSupport.fromNioByteBuffer(nioBuf)
            expect(roundTrip.toByteArray()).toEqual(raw)

            val pipe = KNodeJvmIoSupport.openPipe()
            try {
                val written = KNodeJvmIoSupport.writeFully(pipe.sink(), knodeBuf)
                expect(written).toBe(raw.size)
                val read = KNodeJvmIoSupport.readFully(pipe.source(), raw.size)
                expect(read.toByteArray()).toEqual(raw)
            } finally {
                pipe.sink().close()
                pipe.source().close()
            }

            if (KNodeJvmIoSupport.isUnixDomainSocketSupported()) {
                val addr = KNodeJvmIoSupport.createUnixDomainSocketAddress("/tmp/knode-test.sock")
                expect(addr).toBeNotNull()
            } else {
                expect {
                    KNodeJvmIoSupport.createUnixDomainSocketAddress("/tmp/knode-test.sock")
                }.toThrow(KNodeUnsupportedCapabilityException::class)
            }

            if (KNodeJvmIoSupport.isFfmSupported()) {
                val lookup = KNodeJvmIoSupport.openFfmLookup()
                expect(lookup.linker).toBeNotNull()
            } else {
                expect {
                    KNodeJvmIoSupport.openFfmLookup()
                }.toThrow(KNodeUnsupportedCapabilityException::class)
            }
        }
    }
}
