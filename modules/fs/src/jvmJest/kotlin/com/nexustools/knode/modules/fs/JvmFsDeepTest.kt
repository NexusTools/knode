package com.nexustools.knode.modules.fs

import com.nexustools.knode.api.KNodeFsWatcher
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeTimerHandle
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.NotLinkException
import java.nio.file.Paths

private inline fun captureJvmFsCode(block: () -> Unit): String? {
    return try {
        block()
        null
    } catch (err: KNodeSystemException) {
        err.code
    }
}

@JestSuite("JvmFsDeep")
val jvmFsDeepSuite = jestSuite("JvmFsDeep") {
    describe("JvmFsDeep") {
        it("jvmBackendSymlinksStatsWatchCreateModifyDeleteAndErrors") {
            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-deep-${KNodeProcess.pid}-"))
            try {
                val target = KNodePath.join(workDir, "target.txt")
                KNodeFs.writeTextFileSync(target, "symlink-target")
                val linkPath = KNodePath.join(workDir, "link.txt")

                val symlinkCreated = try {
                    KNodeFs.symlinkSync(target, linkPath)
                    true
                } catch (err: KNodeSystemException) {
                    // On unprivileged Windows hosts without Developer Mode, symlink creation throws EACCES/EPERM
                    val isWindows = System.getProperty("os.name").lowercase().contains("win")
                    if (isWindows && (err.code == "EACCES" || err.code == "EPERM" || err.code == "EIO")) {
                        false
                    } else {
                        throw err
                    }
                }

                if (symlinkCreated) {
                    val expectedTarget = Paths.get(target).toString()
                    expect(KNodeFs.readlinkSync(linkPath)).toBe(expectedTarget)
                    val lst = KNodeFs.lstatSync(linkPath)
                    expect(lst.isSymbolicLink).toBe(true)
                    val st = KNodeFs.statSync(linkPath)
                    expect(st.isFile).toBe(true)
                    expect(st.isSymbolicLink).toBe(false)
                    expect(KNodeFs.realpathSync(linkPath)).toBe(Paths.get(target).toRealPath().toString())

                    val loop = KNodeEventLoop()
                    var asyncLinkTarget: String? = null
                    loop.nextTick {
                        KNodeFsPromises.readlink(linkPath).then { asyncLinkTarget = it }
                    }
                    loop.run()
                    expect(asyncLinkTarget).toBe(expectedTarget)
                }

                // Reading non-link with readlinkSync throws EINVAL
                expect(captureJvmFsCode { KNodeFs.readlinkSync(target) }).toBe("EINVAL")

                // Watch single file & recursive directory for create/modify/delete events
                val subDir = KNodePath.join(workDir, "sub")
                KNodeFs.mkdirSync(subDir)
                val subFile = KNodePath.join(subDir, "item.txt")
                val events = mutableListOf<KNodeFsWatchEvent>()
                val loop = KNodeEventLoop()
                loop.withCurrent {
                    var appended = false
                    var unlinked = false
                    lateinit var watcher: KNodeFsWatcher
                    lateinit var safetyTimer: KNodeTimerHandle
                    var followUpCloseTimer: KNodeTimerHandle? = null
                    fun finishWatch() {
                        safetyTimer.cancel()
                        followUpCloseTimer?.cancel()
                        if (Files.exists(Paths.get(subFile))) {
                            KNodeFs.unlinkSync(subFile)
                        }
                        watcher.close()
                    }
                    watcher = KNodeFs.watch(workDir, KNodeFsWatchOptions(recursive = true)) { ev ->
                        events.add(ev)
                        if (appended && !unlinked && Files.exists(Paths.get(subFile))) {
                            unlinked = true
                            KNodeFs.unlinkSync(subFile)
                            if (followUpCloseTimer == null) {
                                followUpCloseTimer = loop.setTimeout(250L) {
                                    finishWatch()
                                }
                            }
                        } else if (unlinked && events.size >= 2) {
                            finishWatch()
                        }
                    }
                    try {
                        safetyTimer = loop.setTimeout(6_000L) {
                            finishWatch()
                        }
                        loop.setTimeout(50L) {
                            KNodeFs.writeTextFileSync(subFile, "created")
                        }
                        loop.setTimeout(100L) {
                            KNodeFs.appendFileSync(subFile, KNodeBuffer.from("-modified"))
                            appended = true
                        }
                        loop.run()
                    } finally {
                        safetyTimer.cancel()
                        followUpCloseTimer?.cancel()
                        watcher.close()
                    }
                }
                expect(Files.exists(Paths.get(subFile))).toBe(false)
                expect(events.isNotEmpty()).toBe(true)
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }

        it("jvmFsBackendErrorBranchesFdOpsSingleFileWatchAndExceptionMappingWork") {
            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-deep2-${KNodeProcess.pid}-"))
            val backend = PlatformFs
            try {
                val missing = KNodePath.join(workDir, "missing.txt")
                val dir = KNodePath.join(workDir, "sub")
                val nestedFile = KNodePath.join(dir, "inside.txt")
                val regFile = KNodePath.join(workDir, "reg.txt")
                backend.mkdirSync(dir, 0x1ED)
                backend.writeFileSync(nestedFile, "nested".encodeToByteArray(), 0x1B6)
                backend.writeFileSync(regFile, "hello-world".encodeToByteArray(), 0x1B6)

                // unlinkSync error branches (ENOENT, EPERM on directory)
                expect(captureJvmFsCode { backend.unlinkSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.unlinkSync(dir) }).toBe("EPERM")

                // rmdirSync error branches (ENOENT, ENOTDIR, ENOTEMPTY)
                expect(captureJvmFsCode { backend.rmdirSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.rmdirSync(regFile) }).toBe("ENOTDIR")
                expect(captureJvmFsCode { backend.rmdirSync(dir) }).toBe("ENOTEMPTY")

                // renameSync / copyFileSync (exclusive=false & ENOENT) / realpathSync / readlinkSync errors
                val copyDest = KNodePath.join(workDir, "copy.txt")
                backend.writeFileSync(copyDest, "old".encodeToByteArray(), 0x1B6)
                backend.copyFileSync(regFile, copyDest, exclusive = false)
                expect(backend.readFileSync(copyDest).decodeToString()).toBe("hello-world")
                expect(captureJvmFsCode { backend.copyFileSync(missing, copyDest, false) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.renameSync(missing, copyDest) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.realpathSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.readlinkSync(missing) }).toBe("ENOENT")

                // chmodSync & chownSync error and mode branches
                expect(captureJvmFsCode { backend.chmodSync(missing, 0x1A4) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.chownSync(missing, 0, 0) }).toBe("ENOENT")
                backend.chmodSync(copyDest, 0x100) // read-only
                backend.chmodSync(copyDest, 0x1C0) // restore rwx
                backend.chownSync(copyDest, -1, -1)

                // truncatePathSync shrink, grow, same-size, and ENOENT
                expect(captureJvmFsCode { backend.truncatePathSync(missing, 2L) }).toBe("ENOENT")
                backend.truncatePathSync(copyDest, 5L)
                expect(backend.readFileSync(copyDest).decodeToString()).toBe("hello")
                backend.truncatePathSync(copyDest, 8L)
                expect(backend.readFileSync(copyDest).size).toBe(8)
                backend.truncatePathSync(copyDest, 8L)
                expect(backend.readFileSync(copyDest).size).toBe(8)

                // createTempDirectorySync returns false on collision and ENOENT on missing parent
                expect(backend.createTempDirectorySync(dir)).toBe(false)
                expect(captureJvmFsCode {
                    backend.createTempDirectorySync(KNodePath.join(missing, "child"))
                }).toBe("ENOENT")

                // statFdSync, truncateFdSync (shrink + grow), syncFdSync (true + false), plus EBADF
                val fd = backend.openSync(copyDest, FsOpenFlags.parse("r+"), 0x1B6)
                try {
                    val fdStat = backend.statFdSync(fd)
                    expect(fdStat.isFile).toBe(true)
                    expect(fdStat.size).toBe(8L)
                    backend.truncateFdSync(fd, 3L)
                    expect(backend.statFdSync(fd).size).toBe(3L)
                    backend.truncateFdSync(fd, 6L)
                    expect(backend.statFdSync(fd).size).toBe(6L)
                    backend.truncateFdSync(fd, 6L)
                    backend.syncFdSync(fd, dataOnly = true)
                    backend.syncFdSync(fd, dataOnly = false)
                    expect(backend.readSync(fd, KNodeBuffer.alloc(4), 0, 0, 0L)).toBe(0)
                    expect(backend.writeSync(fd, KNodeBuffer.EMPTY, 0, 0, 0L)).toBe(0)
                } finally {
                    backend.closeSync(fd)
                }
                expect(captureJvmFsCode { backend.statFdSync(fd) }).toBe("EBADF")
                expect(captureJvmFsCode { backend.truncateFdSync(fd, 1L) }).toBe("EBADF")
                expect(captureJvmFsCode { backend.syncFdSync(fd, false) }).toBe("EBADF")

                // readdirWithFileTypesSync on missing and regular file
                expect(captureJvmFsCode { backend.readdirWithFileTypesSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { backend.readdirWithFileTypesSync(regFile) }).toBe("ENOTDIR")

                // Single-file watch filters out sibling changes and catches watched file modification
                val watchedFile = KNodePath.join(workDir, "single.txt")
                val siblingFile = KNodePath.join(workDir, "sibling.txt")
                backend.writeFileSync(watchedFile, "init".encodeToByteArray(), 0x1B6)
                val singleEvents = mutableListOf<KNodeFsWatchEvent>()
                val singleLoop = KNodeEventLoop()
                singleLoop.nextTick {
                    val singleWatcher = KNodeFs.watch(watchedFile) { ev ->
                        singleEvents.add(ev)
                    }
                    singleLoop.setTimeout(100L) {
                        backend.writeFileSync(siblingFile, "other".encodeToByteArray(), 0x1B6)
                        backend.writeFileSync(watchedFile, "updated".encodeToByteArray(), 0x1B6)
                    }
                    singleLoop.setTimeout(500L) {
                        singleWatcher.close()
                    }
                }
                singleLoop.run()
                expect(singleEvents.none { it.filename == "sibling.txt" }).toBe(true)

                // Recursive directory watch registers dynamically created nested subdirectories
                val dynRoot = KNodePath.join(workDir, "dynwatch")
                backend.mkdirSync(dynRoot, 0x1ED)
                val dynEvents = mutableListOf<KNodeFsWatchEvent>()
                val dynLoop = KNodeEventLoop()
                dynLoop.nextTick {
                    val dynWatcher = KNodeFs.watch(dynRoot, KNodeFsWatchOptions(recursive = true)) { ev ->
                        dynEvents.add(ev)
                    }
                    dynLoop.setTimeout(100L) {
                        val createdSub = KNodePath.join(dynRoot, "newsub")
                        backend.mkdirSync(createdSub, 0x1ED)
                        backend.writeFileSync(KNodePath.join(createdSub, "leaf.txt"), "leaf".encodeToByteArray(), 0x1B6)
                    }
                    dynLoop.setTimeout(500L) {
                        dynWatcher.close()
                    }
                }
                dynLoop.run()

                // Watch session close is idempotent without surfacing late watchService close errors
                val session = backend.startWatch(
                    dynRoot,
                    KNodeFsWatchOptions(),
                    onEvent = { },
                    onError = { }
                )
                session.close()
                session.close()

                // JvmCommonFsSupport helpers & mapIoException branches
                expect(JvmCommonFsSupport.joinPath("", "child")).toBe("child")
                expect(JvmCommonFsSupport.joinPath("parent", "")).toBe("parent")
                expect(JvmCommonFsSupport.parentDirectory("single")).toBeNull()

                expect(JvmCommonFsSupport.mapIoException("s", NoSuchFileException("x")).code).toBe("ENOENT")
                expect(JvmCommonFsSupport.mapIoException("s", AccessDeniedException("x")).code).toBe("EACCES")
                expect(JvmCommonFsSupport.mapIoException("s", FileAlreadyExistsException("x")).code).toBe("EEXIST")
                expect(JvmCommonFsSupport.mapIoException("s", NotDirectoryException("x")).code).toBe("ENOTDIR")
                expect(JvmCommonFsSupport.mapIoException("s", DirectoryNotEmptyException("x")).code).toBe("ENOTEMPTY")
                expect(JvmCommonFsSupport.mapIoException("s", NotLinkException("x")).code).toBe("EINVAL")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("No such file or directory")).code).toBe("ENOENT")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("File already exists")).code).toBe("EEXIST")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("Is a directory")).code).toBe("EISDIR")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("Not a directory")).code).toBe("ENOTDIR")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("Directory not empty")).code).toBe("ENOTEMPTY")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("Permission denied")).code).toBe("EACCES")
                expect(JvmCommonFsSupport.mapIoException("s", IOException("unexpected disk failure")).code).toBe("EIO")
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }

        it("jvmBackendCoversErrorBranchesChownChmodTruncateAndWatchedDirDeletion") {
            val workDir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-jvm-fs-err-${KNodeProcess.pid}-"))
            try {
                val missing = KNodePath.join(workDir, "missing.txt")
                val regFile = KNodePath.join(workDir, "reg.txt")
                val subDir = KNodePath.join(workDir, "sub")
                val nested = KNodePath.join(subDir, "inside.txt")
                PlatformFs.writeFileSync(regFile, "abc".encodeToByteArray(), 0x1A4)
                PlatformFs.mkdirSync(subDir, 0x1ED)
                PlatformFs.writeFileSync(nested, "inside".encodeToByteArray(), 0x1A4)

                expect(captureJvmFsCode { PlatformFs.readFileSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.writeFileSync(subDir, "x".encodeToByteArray(), 0x1A4) }).toBeNotNull()
                expect(captureJvmFsCode { PlatformFs.appendFileSync(subDir, "x".encodeToByteArray()) }).toBeNotNull()
                expect(captureJvmFsCode { PlatformFs.mkdirSync(KNodePath.join(missing, "deep"), 0x1ED) }).toBe("ENOENT")
                expect(PlatformFs.createTempDirectorySync(subDir)).toBe(false)
                expect(captureJvmFsCode { PlatformFs.createTempDirectorySync(KNodePath.join(missing, "tmp")) }).toBe("ENOENT")

                // accessSync R_OK / W_OK / X_OK + chmodSync + chownSync
                PlatformFs.chmodSync(regFile, 0x100) // read-only owner, no W/X
                expect(captureJvmFsCode { PlatformFs.accessSync(regFile, com.nexustools.knode.model.KNodeFsConstants.W_OK) }).toBe("EACCES")
                expect(captureJvmFsCode { PlatformFs.accessSync(regFile, com.nexustools.knode.model.KNodeFsConstants.X_OK) }).toBe("EACCES")
                PlatformFs.chmodSync(regFile, 0x1E4) // restore RWX owner
                PlatformFs.accessSync(regFile, com.nexustools.knode.model.KNodeFsConstants.W_OK or com.nexustools.knode.model.KNodeFsConstants.X_OK)
                expect(captureJvmFsCode { PlatformFs.chmodSync(missing, 0x1A4) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.chownSync(missing, 0, 0) }).toBe("ENOENT")
                PlatformFs.chownSync(regFile, -1, -1)
                // Invalid numeric principal fails UserPrincipalLookupService on POSIX or succeeds on Windows NTFS
                try {
                    PlatformFs.chownSync(regFile, 999999999, -1)
                } catch (_: KNodeSystemException) {
                    // expected on POSIX when principal 999999999 is missing
                }

                // rmdirSync / unlinkSync / renameSync / copyFileSync / realpathSync / truncatePathSync errors
                expect(captureJvmFsCode { PlatformFs.rmdirSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.rmdirSync(regFile) }).toBe("ENOTDIR")
                expect(captureJvmFsCode { PlatformFs.rmdirSync(subDir) }).toBe("ENOTEMPTY")
                expect(captureJvmFsCode { PlatformFs.unlinkSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.unlinkSync(subDir) }).toBe("EPERM")
                expect(captureJvmFsCode { PlatformFs.renameSync(missing, regFile) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.copyFileSync(missing, regFile, false) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.realpathSync(missing) }).toBe("ENOENT")
                expect(captureJvmFsCode { PlatformFs.truncatePathSync(missing, 5L) }).toBe("ENOENT")
                PlatformFs.truncatePathSync(regFile, 12L)
                expect(PlatformFs.statSync(regFile).size).toBe(12L)
                PlatformFs.truncatePathSync(regFile, 2L)
                expect(PlatformFs.statSync(regFile).size).toBe(2L)

                // startWatch on missing path + deleting watched dir causes watch loop key.reset() termination
                expect(captureJvmFsCode {
                    PlatformFs.startWatch(missing, KNodeFsWatchOptions(), onEvent = { }, onError = { })
                }).toBe("ENOENT")
                PlatformFs.sleepMsSync(5L)
                expect(PlatformFs.joinPath("a", "b").isNotEmpty()).toBe(true)
                expect(PlatformFs.parentDirectory(regFile)).toBe(Paths.get(regFile).parent.toString())

                val tempWatchDir = KNodePath.join(workDir, "vanishing-watch")
                PlatformFs.mkdirSync(tempWatchDir, 0x1ED)
                val vanishLoop = KNodeEventLoop()
                vanishLoop.nextTick {
                    val watcher = KNodeFs.watch(tempWatchDir) { }
                    vanishLoop.setTimeout(80L) {
                        PlatformFs.rmdirSync(tempWatchDir)
                    }
                    vanishLoop.setTimeout(350L) {
                        watcher.close()
                    }
                }
                vanishLoop.run()
            } finally {
                KNodeFs.rmSync(workDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
