package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeEventListener
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeModuleNotEnabledException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsReaddirOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodeProcess

private fun withTempWorkDir(block: (workDir: String, pathSep: String) -> Unit) {
    val baseDir = try {
        KNodeOs.tmpdir()
    } catch (_: KNodeModuleNotEnabledException) {
        return
    }
    if (KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) == null && KNodeFs.resolveBackend() == null) {
        return
    }
    val pathMod = if (baseDir.contains('\\') || (baseDir.length >= 2 && baseDir[1] == ':')) KNodePath.win32 else KNodePath.posix
    val workDir = KNodeFs.mkdtempSync("${baseDir.trimEnd('/', '\\')}${pathMod.sep}knode-fs-ext-${KNodeProcess.pid}-")
    try {
        block(workDir, pathMod.sep)
    } finally {
        KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
    }
}

private inline fun captureFsCode(block: () -> Unit): String? {
    return try {
        block()
        null
    } catch (err: KNodeException) {
        err.code
    }
}

@JestSuite("FsExtended")
val fsExtendedSuite = jestSuite("FsExtended") {
    describe("FsExtended") {
        it("openFlagsParsesAllModesAndRejectsInvalidFlag") {
            val cases = listOf(
                "r" to listOf(true, false, false, false, false, false),
                "rs" to listOf(true, false, false, false, false, false),
                "sr" to listOf(true, false, false, false, false, false),
                "r+" to listOf(true, true, false, false, false, false),
                "rs+" to listOf(true, true, false, false, false, false),
                "sr+" to listOf(true, true, false, false, false, false),
                "w" to listOf(false, true, true, false, true, false),
                "wx" to listOf(false, true, true, true, true, false),
                "xw" to listOf(false, true, true, true, true, false),
                "w+" to listOf(true, true, true, false, true, false),
                "wx+" to listOf(true, true, true, true, true, false),
                "xw+" to listOf(true, true, true, true, true, false),
                "a" to listOf(false, true, true, false, false, true),
                "ax" to listOf(false, true, true, true, false, true),
                "xa" to listOf(false, true, true, true, false, true),
                "a+" to listOf(true, true, true, false, false, true),
                "ax+" to listOf(true, true, true, true, false, true),
                "xa+" to listOf(true, true, true, true, false, true)
            )
            for ((flag, expected) in cases) {
                val parsed = FsOpenFlags.parse(flag)
                expect(listOf(parsed.read, parsed.write, parsed.create, parsed.exclusive, parsed.truncate, parsed.append))
                    .toEqual(expected)
            }
            expect(captureFsCode { FsOpenFlags.parse("rw") }).toBe("ERR_INVALID_ARG_VALUE")
        }

        it("fileHandleOperationsTruncateSyncCloseAndErrorsWork") {
            withTempWorkDir { workDir, sep ->
                val path = "$workDir${sep}handle.bin"
                val emptyPath = "$workDir${sep}empty.bin"
                KNodeFs.writeFileSync(emptyPath, KNodeBuffer.EMPTY)

                val loop = KNodeEventLoop()
                var readBack = ""
                var emptyReadLen = -1
                var statSize = -1L
                var errAfterClose: Throwable? = null
                var asyncErr: Throwable? = null

                loop.nextTick {
                    KNodeFsPromises.open(emptyPath, "r").thenCompose { emptyHandle ->
                        emptyHandle.readFile().thenCompose { buf ->
                            emptyReadLen = buf.length
                            emptyHandle.close()
                        }
                    }.catchError { asyncErr = it }

                    KNodeFsPromises.open(path, "w+").thenCompose { fh ->
                        fh.writeString("0123456789", 0L, KNodeBufferEncoding.UTF8).thenCompose { written ->
                            expect(written).toBe(10)
                            fh.sync()
                        }.thenCompose {
                            fh.datasync()
                        }.thenCompose {
                            fh.truncate(16L)
                        }.thenCompose {
                            fh.stat()
                        }.thenCompose { st ->
                            statSize = st.size
                            fh.truncate(5L)
                        }.thenCompose {
                            val buf = KNodeBuffer.alloc(5)
                            fh.read(buf, 0, 5, 0L).then { n ->
                                expect(n).toBe(5)
                                readBack = buf.toString()
                            }
                        }.thenCompose {
                            fh.write(KNodeBuffer.from("XY"), 0, 2, 1L)
                        }.thenCompose {
                            fh.readFile()
                        }.thenCompose { full ->
                            expect(full.toString()).toBe("0XY34")
                            fh.close()
                        }.thenCompose {
                            // Double close is idempotent
                            fh.close()
                        }.then {
                            expect(fh.isDisposed).toBe(true)
                            try {
                                fh.stat()
                            } catch (err: Throwable) {
                                errAfterClose = err
                            }
                        }
                    }.catchError { asyncErr = it }
                }
                loop.run()
                expect(asyncErr).toBeNull()
                expect(emptyReadLen).toBe(0)
                expect(statSize).toBe(16L)
                expect(readBack).toBe("01234")
                expect((errAfterClose as? KNodeException)?.code).toBe("ERR_INVALID_STATE")

                // Sync fd EBADF & out-of-range buffer errors
                val fd = KNodeFs.openSync(path, "r")
                KNodeFs.closeSync(fd)
                expect(captureFsCode { KNodeFs.closeSync(fd) }).toBe("EBADF")
                expect(captureFsCode { KNodeFs.readSync(fd, KNodeBuffer.alloc(4)) }).toBe("EBADF")
                expect(captureFsCode { KNodeFs.writeSync(fd, KNodeBuffer.from("a")) }).toBe("EBADF")
                expect(captureFsCode {
                    KNodeFs.readSync(fd, KNodeBuffer.alloc(4), offset = 3, length = 2)
                }).toBe("ERR_OUT_OF_RANGE")
            }
        }

        it("readAndWriteStreamsSupportRangeChunkingBackpressureAndErrors") {
            withTempWorkDir { workDir, sep ->
                val srcPath = "$workDir${sep}stream-src.txt"
                val bigText = "ABCDEFGHIJ".repeat(250) // 2500 bytes (> 1024 highWaterMark)
                KNodeFs.writeTextFileSync(srcPath, bigText)

                val loop = KNodeEventLoop()
                val slicedChunks = mutableListOf<KNodeBuffer>()
                var openFd = -1
                var bigRead: KNodeBuffer? = null
                var missingErr: Throwable? = null
                var wxErr: Throwable? = null
                var streamErr: Throwable? = null

                val destPath = "$workDir${sep}stream-dest.txt"
                val existingPath = "$workDir${sep}existing.txt"
                KNodeFs.writeTextFileSync(existingPath, "exists")

                loop.nextTick {
                    // Range read [start=5, end=16] with small highWaterMark=4 forces multiple chunks
                    val rangeRs = KNodeFs.createReadStream(
                        srcPath,
                        KNodeFsReadStreamOptions(start = 5L, end = 16L, highWaterMark = 4)
                    )
                    (rangeRs as FsReadStream).subscribe("open", KNodeEventListener { args ->
                        openFd = args.firstOrNull() as? Int ?: -1
                    })
                    rangeRs.onData { slicedChunks.add(it) }
                    rangeRs.onError { streamErr = it }

                    // Multi-chunk read without end (exercises highWaterMark >= 1024 path)
                    val fullRs = KNodeFs.createReadStream(srcPath, KNodeFsReadStreamOptions(highWaterMark = 1024))
                    fullRs.readAll().then { bigRead = it }.catchError { streamErr = it }

                    // Missing file error event
                    val missingRs = KNodeFs.createReadStream("$workDir${sep}missing.txt")
                    missingRs.onError { missingErr = it }
                    missingRs.resume()

                    // WriteStream with small highWaterMark (triggers backpressure false + drain) & start offset
                    val ws = KNodeFs.createWriteStream(
                        destPath,
                        KNodeFsWriteStreamOptions(flags = "w", highWaterMark = 8)
                    )
                    var sawDrain = false
                    ws.onDrain { sawDrain = true }
                    val acceptedFirst = ws.write(KNodeBuffer.from("0123456789ABCDEF"))
                    expect(acceptedFirst).toBe(false)
                    ws.end(KNodeBuffer.from("!")).then {
                        expect(sawDrain || ws.isFinished).toBe(true)
                    }.catchError { streamErr = it }

                    // Exclusive write stream on existing file fails with EEXIST
                    val wxWs = KNodeFs.createWriteStream(existingPath, KNodeFsWriteStreamOptions(flags = "wx"))
                    wxWs.onError { wxErr = it }
                    wxWs.write(KNodeBuffer.from("fail"))
                    wxWs.end().catchError { if (wxErr == null) wxErr = it }
                }
                loop.run()

                expect(streamErr).toBeNull()
                expect(openFd).toBeGreaterThanOrEqual(0)
                expect(KNodeBuffer.concat(slicedChunks).toString()).toBe(bigText.substring(5, 17))
                expect(bigRead?.toString()).toBe(bigText)
                expect((missingErr as? KNodeSystemException)?.code).toBe("ENOENT")
                expect(KNodeFs.readTextFileSync(destPath)).toBe("0123456789ABCDEF!")
                expect(wxErr).toBeNotNull()

                // Append writeStream + start offset writeStream
                val startPath = "$workDir${sep}offset.txt"
                KNodeFs.writeTextFileSync(startPath, "hello world")
                val offsetLoop = KNodeEventLoop()
                offsetLoop.nextTick {
                    val offsetWs = KNodeFs.createWriteStream(startPath, KNodeFsWriteStreamOptions(flags = "r+", start = 6L))
                    offsetWs.end(KNodeBuffer.from("KNODE")).catchError { streamErr = it }
                }
                offsetLoop.run()
                expect(streamErr).toBeNull()
                expect(KNodeFs.readTextFileSync(startPath)).toBe("hello KNODE")
            }
        }

        it("fsPromisesDirectoryOpsErrorsAndWatcherAbortWork") {
            withTempWorkDir { workDir, sep ->
                // Error codes: ENOENT, EEXIST, ENOTDIR, EISDIR
                val missing = "$workDir${sep}no-such-file.txt"
                expect(captureFsCode { KNodeFs.statSync(missing) }).toBe("ENOENT")
                expect(captureFsCode { KNodeFs.accessSync(missing) }).toBe("ENOENT")
                expect(captureFsCode { KNodeFs.unlinkSync(missing) }).toBe("ENOENT")
                expect(captureFsCode { KNodeFs.rmdirSync(missing) }).toBe("ENOENT")
                expect(captureFsCode { KNodeFs.rmSync(missing) }).toBe("ENOENT")
                expect(KNodeFs.existsSync(missing)).toBe(false)

                // rmSync(force = true) ignores ENOENT
                KNodeFs.rmSync(missing, KNodeFsRmOptions(force = true))

                val fileA = "$workDir${sep}fileA.txt"
                KNodeFs.writeTextFileSync(fileA, "hello")
                expect(captureFsCode { KNodeFs.readdirSync(fileA) }).toBe("ENOTDIR")
                expect(captureFsCode { KNodeFs.rmdirSync(fileA) }).toBe("ENOTDIR")
                expect(captureFsCode {
                    KNodeFs.mkdirSync("$fileA${sep}child", KNodeFsMkdirOptions(recursive = true))
                }).toBe("ENOTDIR")

                val dirA = "$workDir${sep}dirA"
                expect(KNodeFs.mkdirSync(dirA)).toBeNull()
                expect(captureFsCode { KNodeFs.mkdirSync(dirA) }).toBe("EEXIST")
                expect(KNodeFs.mkdirSync(dirA, KNodeFsMkdirOptions(recursive = true))).toBeNull()
                expect(captureFsCode { KNodeFs.rmSync(dirA) }).toBe("EISDIR")

                // copyFile COPYFILE_EXCL fails with EEXIST
                val fileB = "$workDir${sep}fileB.txt"
                KNodeFs.copyFileSync(fileA, fileB, KNodeFsConstants.COPYFILE_EXCL)
                expect(captureFsCode {
                    KNodeFs.copyFileSync(fileA, fileB, KNodeFsConstants.COPYFILE_EXCL)
                }).toBe("EEXIST")

                // truncateSync shrink & grow
                KNodeFs.truncateSync(fileB, 2L)
                expect(KNodeFs.readTextFileSync(fileB)).toBe("he")
                KNodeFs.truncateSync(fileB, 5L)
                expect(KNodeFs.statSync(fileB).size).toBe(5L)

                // chmodSync & chownSync
                KNodeFs.chmodSync(fileB, 0x1A4)
                KNodeFs.chownSync(fileB, -1, -1)

                // readdirWithFileTypesSync recursive
                val subFile = "$dirA${sep}nested.txt"
                KNodeFs.writeTextFileSync(subFile, "sub")
                val dirents = KNodeFs.readdirWithFileTypesSync(workDir, KNodeFsReaddirOptions(recursive = true))
                expect(dirents.any { it.name == "dirA" && it.isDirectory }).toBe(true)
                expect(dirents.any { it.name == "nested.txt" && it.isFile }).toBe(true)

                // KNodeFsPromises async operations
                val loop = KNodeEventLoop()
                var promiseDir: String? = null
                var promiseText: String? = null
                var promiseDirents: List<KNodeFsDirent>? = null
                var promiseReal: String? = null
                var promiseErr: Throwable? = null
                loop.nextTick {
                    KNodeFsPromises.mkdtemp("$workDir${sep}p-").thenCompose { tmp ->
                        promiseDir = tmp
                        val pFile = "$tmp${sep}async.txt"
                        KNodeFsPromises.mkdir("$tmp${sep}sub", KNodeFsMkdirOptions(recursive = true)).thenCompose {
                            KNodeFsPromises.writeTextFile(pFile, "A")
                        }.thenCompose {
                            KNodeFsPromises.appendFile(pFile, KNodeBuffer.from("B"))
                        }.thenCompose {
                            KNodeFsPromises.access(pFile, KNodeFsConstants.R_OK or KNodeFsConstants.W_OK)
                        }.thenCompose {
                            KNodeFsPromises.readTextFile(pFile)
                        }.thenCompose { txt ->
                            promiseText = txt
                            KNodeFsPromises.lstat(pFile)
                        }.thenCompose {
                            KNodeFsPromises.realpath(pFile)
                        }.thenCompose { rp ->
                            promiseReal = rp
                            KNodeFsPromises.readdirWithFileTypes(tmp, KNodeFsReaddirOptions(recursive = true))
                        }.thenCompose { entries ->
                            promiseDirents = entries
                            KNodeFsPromises.truncate(pFile, 1L)
                        }.thenCompose {
                            KNodeFsPromises.chmod(pFile, 0x1A4)
                        }.thenCompose {
                            KNodeFsPromises.copyFile(pFile, "$tmp${sep}copy.txt")
                        }.thenCompose {
                            KNodeFsPromises.rename("$tmp${sep}copy.txt", "$tmp${sep}moved.txt")
                        }.thenCompose {
                            KNodeFsPromises.unlink("$tmp${sep}moved.txt")
                        }.thenCompose {
                            KNodeFsPromises.rmdir("$tmp${sep}sub")
                        }.thenCompose {
                            KNodeFsPromises.rm(tmp, KNodeFsRmOptions(recursive = true, force = true))
                        }
                    }.catchError { promiseErr = it }
                }
                loop.run()
                expect(promiseErr).toBeNull()
                expect(promiseDir).toBeNotNull()
                expect(promiseText).toBe("AB")
                expect(promiseReal).toBeNotNull()
                expect(promiseDirents?.any { it.name == "async.txt" } == true).toBe(true)
                expect(KNodeFs.existsSync(promiseDir!!)).toBe(false)

                // Watcher: ENOENT on missing path must not leak an active loop ref, pre-aborted signal, active abort signal
                val missingWatchLoop = KNodeEventLoop()
                missingWatchLoop.withCurrent {
                    expect(captureFsCode { KNodeFs.watch(missing) }).toBe("ENOENT")
                    missingWatchLoop.run()
                }

                val preAborted = KNodeAbortController().apply { abort() }
                val deadWatcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(signal = preAborted.signal))
                expect(deadWatcher.isDisposed).toBe(true)

                val liveCtrl = KNodeAbortController()
                var closeCount = 0
                val events = mutableListOf<KNodeFsWatchEvent>()
                val watchLoop = KNodeEventLoop()
                watchLoop.withCurrent {
                    val watcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(persistent = true, recursive = true, signal = liveCtrl.signal)) {
                        events.add(it)
                    }
                    try {
                        watcher.onClose { closeCount++ }
                        watcher.unref().ref()
                        watchLoop.setTimeout(100L) {
                            KNodeFs.writeTextFileSync("$workDir${sep}watch-trigger.txt", "1")
                        }
                        watchLoop.setTimeout(350L) {
                            liveCtrl.abort()
                        }
                        watchLoop.run()
                    } finally {
                        watcher.close()
                    }
                    expect(watcher.isDisposed).toBe(true)
                }
                expect(closeCount).toBe(1)
            }
        }
    }
}
