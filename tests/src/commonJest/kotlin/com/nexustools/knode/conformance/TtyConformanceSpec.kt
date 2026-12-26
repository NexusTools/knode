package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

@JestSuite("TtyConformance")
val ttyConformanceSpec = jestSuite("TtyConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:tty detection and stream contracts") {
        it("reports isatty for invalid/negative fds and checks stream capabilities") {
            val tty = KNode.tty
            expect(KNode.require(KNodeModuleId.TTY.specifier)).toBe(tty)
            expect(tty.isatty(-1)).toBe(false)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { tty.createReadStream(0) }.toThrow(KNodeUnsupportedCapabilityException::class)
                expect { tty.createWriteStream(1) }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            if (ConformancePlatformSupport.isNodeJs && !tty.isatty(1)) {
                expect { tty.createWriteStream(1) }.toThrow()
            } else {
                val writeStream = tty.createWriteStream(1)
                try {
                    expect(writeStream.getColorDepth()).toBeGreaterThanOrEqual(1)
                    expect(writeStream.hasColors(2)).toBe(true)
                    val resizeDisp = writeStream.onResize { }
                    resizeDisp.dispose()
                    expect(resizeDisp.isDisposed).toBe(true)
                } finally {
                    writeStream.dispose()
                }
            }

            if (ConformancePlatformSupport.isNodeJs && !tty.isatty(0)) {
                expect { tty.createReadStream(0) }.toThrow()
            } else {
                val readStream = tty.createReadStream(0)
                try {
                    expect(readStream.isRaw).toBe(false)
                } finally {
                    readStream.dispose()
                }
            }
        }
    }
}
