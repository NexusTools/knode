package com.nexustools.knode.conformance

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("FsConformance")
val fsConformanceSpec = jestSuite("FsConformance") {
    beforeEach {
        KNodeModuleRegistry.clear()
        ConformancePlatformSupport.installRuntime()
    }

    afterEach {
        KNodeModuleRegistry.clear()
    }

    describe("node:fs edge cases mirrored from test-fs-*.js") {
        it("performs sync, fd, async promise, and stream file operations or enforces browser OPFS contract") {
            val fs = KNode.fs
            expect(KNode.require(KNodeModuleId.FS.specifier)).toBe(fs)

            if (ConformancePlatformSupport.isBrowserSandbox) {
                expect { fs.existsSync("/tmp/x") }.toThrow(KNodeUnsupportedCapabilityException::class)
                return@it
            }

            val path = KNode.path
            val baseTmp = KNode.os.tmpdir()
            val workDir = fs.mkdtempSync(
                "${baseTmp.trimEnd('/', '\\')}${path.sep}knode-fs-conf-${KNodeProcess.pid}-"
            )
            try {
                val nested = path.join(workDir, "dir1", "dir2")
                fs.mkdirSync(nested, KNodeFsMkdirOptions(recursive = true))
                val fileA = path.join(nested, "alpha.txt")
                fs.writeTextFileSync(fileA, "hello ")
                fs.appendFileSync(fileA, KNodeBuffer.from("world"))
                expect(fs.existsSync(fileA)).toBe(true)
                expect(fs.readTextFileSync(fileA)).toBe("hello world")

                val stat = fs.statSync(fileA)
                expect(stat.isFile).toBe(true)
                expect(stat.size).toBe(11L)

                val fileB = path.join(nested, "beta.txt")
                fs.copyFileSync(fileA, fileB)
                val fileC = path.join(nested, "gamma.txt")
                fs.renameSync(fileB, fileC)
                expect(fs.existsSync(fileB)).toBe(false)
                expect(fs.existsSync(fileC)).toBe(true)

                val entries = fs.readdirSync(workDir, KNodeFsReaddirOptions(recursive = true))
                expect(entries.any { it.endsWith("alpha.txt") }).toBe(true)
                expect(entries.any { it.endsWith("gamma.txt") }).toBe(true)

                val fd = fs.openSync(fileC, "r+")
                try {
                    val readBuf = KNodeBuffer.alloc(5)
                    expect(fs.readSync(fd, readBuf, 0, 5, 6L)).toBe(5)
                    expect(readBuf.toString()).toBe("world")
                    fs.writeSync(fd, KNodeBuffer.from("KNODE"), 0, 5, 6L)
                } finally {
                    fs.closeSync(fd)
                }
                expect(fs.readTextFileSync(fileC)).toBe("hello KNODE")

                val missing = path.join(workDir, "does-not-exist.txt")
                expect { fs.readFileSync(missing) }.toThrow(KNodeSystemException::class)

                val asyncText = ConformanceLoopHelper.awaitPromise {
                    fs.readTextFile(fileC, KNodeBufferEncoding.UTF8)
                }
                expect(asyncText).toBe("hello KNODE")

                val streamedOut = path.join(workDir, "streamed.txt")
                ConformanceLoopHelper.awaitPromise {
                    val rs = fs.createReadStream(fileC)
                    val ws = fs.createWriteStream(streamedOut)
                    rs.pipe(ws, endDestination = true)
                }
                expect(fs.readTextFileSync(streamedOut)).toBe("hello KNODE")
            } finally {
                fs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
