package com.nexustools.knode.modules.fs

import com.nexustools.knode.KNode
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("KNodeFs")
val knodeFsSuite = jestSuite("KNodeFs") {
    describe("KNodeFs") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("fileDirectoryFdStreamsAndPromisesOperateEndToEnd") {
            val workDir = try {
                val baseDir = KNodeOs.tmpdir()
                val pathMod = if (baseDir.contains('\\') || (baseDir.length >= 2 && baseDir[1] == ':')) KNodePath.win32 else KNodePath.posix
                KNodeFs.mkdtempSync("${baseDir.trimEnd('/', '\\')}${pathMod.sep}knode-fs-test-${KNodeProcess.pid}-")
            } catch (_: KNodeModuleNotEnabledException) {
                return@it
            } catch (_: KNodeUnsupportedCapabilityException) {
                return@it
            }
            val pathMod = if (workDir.contains('\\') || (workDir.length >= 2 && workDir[1] == ':')) KNodePath.win32 else KNodePath.posix
            try {
                val nested = pathMod.join(workDir, "a", "b")
                val createdRoot = KNodeFs.mkdirSync(nested, KNodeFsMkdirOptions(recursive = true))
                expect(createdRoot).toBe(pathMod.join(workDir, "a"))

                val filePath = pathMod.join(nested, "hello.txt")
                KNodeFs.writeTextFileSync(filePath, "hello ", KNodeBufferEncoding.UTF8)
                KNodeFs.appendFileSync(filePath, KNodeBuffer.from("knode"))
                expect(KNodeFs.existsSync(filePath)).toBe(true)
                expect(KNodeFs.readTextFileSync(filePath)).toBe("hello knode")

                val st = KNodeFs.statSync(filePath)
                expect(st.isFile).toBe(true)
                expect(st.size).toBe(11L)

                val copied = pathMod.join(nested, "copied.txt")
                KNodeFs.copyFileSync(filePath, copied)
                expect(KNodeFs.readTextFileSync(copied)).toBe("hello knode")

                val renamed = pathMod.join(nested, "renamed.txt")
                KNodeFs.renameSync(copied, renamed)
                expect(KNodeFs.existsSync(copied)).toBe(false)
                expect(KNodeFs.existsSync(renamed)).toBe(true)

                val entries = KNodeFs.readdirSync(workDir, KNodeFsReaddirOptions(recursive = true))
                expect(entries.any { it.endsWith("hello.txt") }).toBe(true)
                expect(entries.any { it.endsWith("renamed.txt") }).toBe(true)

                val fd = KNodeFs.openSync(renamed, "r+")
                try {
                    val readBuf = KNodeBuffer.alloc(5)
                    val n = KNodeFs.readSync(fd, readBuf, 0, 5, 6L)
                    expect(n).toBe(5)
                    expect(readBuf.toString()).toBe("knode")
                    KNodeFs.writeSync(fd, KNodeBuffer.from("WORLD"), 0, 5, 6L)
                } finally {
                    KNodeFs.closeSync(fd)
                }
                expect(KNodeFs.readTextFileSync(renamed)).toBe("hello WORLD")

                // Async promises + FileHandle + streams
                val loop = KNodeEventLoop()
                val prevLoop = KNodeEventLoop.setCurrent(loop)
                val streamedOutPath = pathMod.join(workDir, "streamed.txt")
                var asyncRead = ""
                var handleSize = -1L
                var err: Throwable? = null
                try {
                    loop.withCurrent {
                        KNodeFs.promises.readTextFile(renamed)
                            .then { text ->
                                asyncRead = text
                            }.catchError { err = it }

                        KNodeFs.promises.open(renamed, "r").thenCompose { fh ->
                            fh.stat().thenCompose { fstat ->
                                handleSize = fstat.size
                                fh.close()
                            }
                        }.catchError { err = it }

                        val rs = KNodeFs.createReadStream(renamed)
                        val ws = KNodeFs.createWriteStream(streamedOutPath)
                        rs.pipe(ws, endDestination = true).catchError {
                            err = it
                            0L
                        }
                    }
                    loop.run()
                } finally {
                    KNodeEventLoop.setCurrent(prevLoop)
                }
                err?.let { throw it }
                expect(asyncRead).toBe("hello WORLD")
                expect(handleSize).toBe(11L)
                expect(KNodeFs.readTextFileSync(streamedOutPath)).toBe("hello WORLD")

                KNodeModuleRegistry.registerProvider(KNodeFsModuleProvider)
                expect(KNode.fs).toBe(KNodeFs)
                expect(KNode.isModuleLoaded(KNodeModuleId.FS)).toBe(true)
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
