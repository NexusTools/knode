package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsStats
import java.io.File
import java.nio.file.Files

private inline fun captureAndroidFsCode(block: () -> Unit): String? =
    try {
        block()
        null
    } catch (err: KNodeSystemException) {
        err.code
    }

@JestSuite("AndroidFsBackend")
val androidFsBackendSuite = jestSuite("AndroidFsBackend") {
    describe("AndroidFsBackend") {
        it("androidBackendUsesInjectableOsAdapterAndAtomicExclusiveOpen") {
            val tmpDir = Files.createTempDirectory("knode-android-fs-test-").toFile()
            try {
                var chmodCalls = 0
                val innerAdapter = createDefaultAndroidFsOsAdapter()
                val spyAdapter = object : AndroidFsOsAdapter {
                    override fun chmod(path: String, mode: Int) {
                        chmodCalls++
                        innerAdapter.chmod(path, mode)
                    }
                    override fun chmodBestEffort(path: String, mode: Int) = innerAdapter.chmodBestEffort(path, mode)
                    override fun access(path: String, mode: Int) = innerAdapter.access(path, mode)
                    override fun stat(path: String): KNodeFsStats = innerAdapter.stat(path)
                    override fun lstat(path: String): KNodeFsStats = innerAdapter.lstat(path)
                    override fun mkdir(path: String, mode: Int) = innerAdapter.mkdir(path, mode)
                    override fun unlink(path: String) = innerAdapter.unlink(path)
                    override fun rename(oldPath: String, newPath: String) = innerAdapter.rename(oldPath, newPath)
                    override fun symlink(target: String, path: String) = innerAdapter.symlink(target, path)
                    override fun readlink(path: String): String = innerAdapter.readlink(path)
                    override fun chown(path: String, uid: Int, gid: Int) = innerAdapter.chown(path, uid, gid)
                }

                PlatformFs.osAdapterOverride = spyAdapter
                val target = File(tmpDir, "exclusive.txt").absolutePath
                val fd = PlatformFs.openSync(target, FsOpenFlags.parse("wx"), 0x1A4)
                PlatformFs.closeSync(fd)

                var eexistCode: String? = null
                try {
                    PlatformFs.openSync(target, FsOpenFlags.parse("wx"), 0x1A4)
                } catch (err: KNodeSystemException) {
                    eexistCode = err.code
                }
                expect(eexistCode).toBe("EEXIST")

                PlatformFs.chmodSync(target, 0x1A4)
                expect(chmodCalls).toBe(1)

                // Exercise real HostJvmAndroidFsOsAdapter + androidMain PlatformFs methods end-to-end
                PlatformFs.osAdapterOverride = null
                val dataPath = File(tmpDir, "data.txt").absolutePath
                PlatformFs.writeFileSync(dataPath, "hello".encodeToByteArray(), 0x1A4)
                expect(PlatformFs.readFileSync(dataPath).decodeToString()).toBe("hello")
                PlatformFs.appendFileSync(dataPath, "-world".encodeToByteArray())
                expect(PlatformFs.readFileSync(dataPath).decodeToString()).toBe("hello-world")

                // accessSync + chmodSync + chownSync
                PlatformFs.accessSync(dataPath, KNodeFsConstants.F_OK)
                PlatformFs.accessSync(dataPath, KNodeFsConstants.R_OK or KNodeFsConstants.W_OK)
                expect(captureAndroidFsCode {
                    PlatformFs.accessSync(File(tmpDir, "missing.txt").absolutePath, KNodeFsConstants.F_OK)
                }).toBe("ENOENT")
                expect(captureAndroidFsCode {
                    PlatformFs.chmodSync(File(tmpDir, "missing.txt").absolutePath, 0x1A4)
                }).toBe("ENOENT")
                PlatformFs.chownSync(dataPath, 0, 0)
                expect(captureAndroidFsCode {
                    PlatformFs.chownSync(File(tmpDir, "missing.txt").absolutePath, 0, 0)
                }).toBe("ENOENT")

                // mkdirSync, readdirWithFileTypesSync, copyFileSync, renameSync, truncate, fd ops
                val subDir = File(tmpDir, "subdir").absolutePath
                PlatformFs.mkdirSync(subDir, 0x1ED)
                expect(captureAndroidFsCode { PlatformFs.mkdirSync(subDir, 0x1ED) }).toBe("EEXIST")
                expect(captureAndroidFsCode {
                    PlatformFs.mkdirSync(File(subDir, "a/b").absolutePath, 0x1ED)
                }).toBe("ENOENT")
                val entries = PlatformFs.readdirWithFileTypesSync(tmpDir.absolutePath)
                expect(entries.any { it.name == "data.txt" && it.isFile }).toBe(true)
                expect(entries.any { it.name == "subdir" && it.isDirectory }).toBe(true)
                expect(captureAndroidFsCode { PlatformFs.readdirWithFileTypesSync(dataPath) }).toBe("ENOTDIR")
                expect(captureAndroidFsCode { PlatformFs.readFileSync(subDir) }).toBe("EISDIR")

                val copyPath = File(tmpDir, "copy.txt").absolutePath
                PlatformFs.copyFileSync(dataPath, copyPath, exclusive = true)
                expect(captureAndroidFsCode {
                    PlatformFs.copyFileSync(dataPath, copyPath, exclusive = true)
                }).toBe("EEXIST")
                PlatformFs.copyFileSync(dataPath, copyPath, exclusive = false)
                expect(PlatformFs.readFileSync(copyPath).decodeToString()).toBe("hello-world")

                val renamedPath = File(tmpDir, "renamed.txt").absolutePath
                PlatformFs.renameSync(copyPath, renamedPath)
                expect(captureAndroidFsCode {
                    PlatformFs.renameSync(copyPath, renamedPath)
                }).toBe("ENOENT")
                expect(PlatformFs.realpathSync(renamedPath).endsWith("renamed.txt")).toBe(true)

                // fd read / write / ftruncate / fsync / fdatasync / fstat / truncatePathSync / close
                val rwFd = PlatformFs.openSync(renamedPath, FsOpenFlags.parse("r+"), 0x1A4)
                try {
                    val buf = KNodeBuffer.alloc(5)
                    expect(PlatformFs.readSync(rwFd, buf, 0, 5, 0L)).toBe(5)
                    expect(buf.toString()).toBe("hello")
                    expect(PlatformFs.writeSync(rwFd, KNodeBuffer.from("HELLO"), 0, 5, 0L)).toBe(5)
                    PlatformFs.syncFdSync(rwFd, dataOnly = false)
                    PlatformFs.syncFdSync(rwFd, dataOnly = true)
                    PlatformFs.truncateFdSync(rwFd, 5L)
                    expect(PlatformFs.statFdSync(rwFd).size).toBe(5L)
                } finally {
                    PlatformFs.closeSync(rwFd)
                }
                expect(PlatformFs.readFileSync(renamedPath).decodeToString()).toBe("HELLO")
                PlatformFs.truncatePathSync(renamedPath, 2L)
                expect(PlatformFs.readFileSync(renamedPath).decodeToString()).toBe("HE")
                expect(captureAndroidFsCode { PlatformFs.closeSync(99999) }).toBe("EBADF")

                // stat / lstat / symlink / readlink / unlink / rmdir
                val st = PlatformFs.statSync(renamedPath)
                expect(st.isFile).toBe(true)
                expect(PlatformFs.lstatSync(subDir).isDirectory).toBe(true)
                expect(captureAndroidFsCode { PlatformFs.unlinkSync(subDir) }).toBe("EPERM")
                expect(captureAndroidFsCode {
                    PlatformFs.unlinkSync(File(tmpDir, "absent").absolutePath)
                }).toBe("ENOENT")

                val linkPath = File(tmpDir, "sym.txt").absolutePath
                val linkOk = try {
                    PlatformFs.symlinkSync(renamedPath, linkPath, null)
                    true
                } catch (err: KNodeSystemException) {
                    val isWin = System.getProperty("os.name").lowercase().contains("win")
                    if (isWin && (err.code == "EACCES" || err.code == "EPERM" || err.code == "EIO")) false else throw err
                }
                if (linkOk) {
                    expect(PlatformFs.readlinkSync(linkPath)).toBe(renamedPath)
                    expect(PlatformFs.lstatSync(linkPath).isSymbolicLink).toBe(true)
                    PlatformFs.unlinkSync(linkPath)
                }
                expect(captureAndroidFsCode { PlatformFs.readlinkSync(renamedPath) }).toBe("EINVAL")

                PlatformFs.unlinkSync(renamedPath)
                PlatformFs.unlinkSync(dataPath)
                PlatformFs.unlinkSync(target)
                expect(captureAndroidFsCode { PlatformFs.rmdirSync(File(tmpDir, "missingDir").absolutePath) }).toBe("ENOENT")
                PlatformFs.rmdirSync(subDir)
                expect(PlatformFs.createTempDirectorySync(File(tmpDir, "created-tmp").absolutePath)).toBe(true)
                expect(PlatformFs.createTempDirectorySync(File(tmpDir, "created-tmp").absolutePath)).toBe(false)

                // Additional HostJvmAndroidFsOsAdapter edge paths: chmod readonly/executable, access W_OK/X_OK,
                // chmodBestEffort (existing & absent), lstat file & ENOENT, rename failure to bad dir, sleepMsSync
                val permPath = File(tmpDir, "perm.txt").absolutePath
                PlatformFs.writeFileSync(permPath, "perm".encodeToByteArray(), 0x1E4)
                val adapter = createDefaultAndroidFsOsAdapter()
                adapter.chmodBestEffort(permPath, 0x100) // writable=false, executable=false
                adapter.chmodBestEffort(File(tmpDir, "absent-best-effort.txt").absolutePath, 0x1A4)
                expect(captureAndroidFsCode {
                    PlatformFs.accessSync(permPath, KNodeFsConstants.W_OK)
                }).toBe("EACCES")
                expect(captureAndroidFsCode {
                    PlatformFs.accessSync(permPath, KNodeFsConstants.X_OK)
                }).toBe("EACCES")
                adapter.chmod(permPath, 0x1E4) // restore RWX
                PlatformFs.accessSync(permPath, KNodeFsConstants.R_OK or KNodeFsConstants.W_OK or KNodeFsConstants.X_OK)
                expect(PlatformFs.lstatSync(permPath).isFile).toBe(true)
                expect(captureAndroidFsCode { PlatformFs.statSync(File(tmpDir, "absent-stat.txt").absolutePath) }).toBe("ENOENT")
                expect(captureAndroidFsCode { PlatformFs.lstatSync(File(tmpDir, "absent-lstat.txt").absolutePath) }).toBe("ENOENT")
                expect(captureAndroidFsCode {
                    PlatformFs.renameSync(permPath, File(tmpDir, "no-such-dir/out.txt").absolutePath)
                }).toBe("EIO")
                PlatformFs.sleepMsSync(2L)
                expect(PlatformFs.joinPath("a", "b").isNotEmpty()).toBe(true)
                expect(PlatformFs.parentDirectory(permPath)).toBeNotNull()
                PlatformFs.unlinkSync(permPath)
            } finally {
                PlatformFs.osAdapterOverride = null
                tmpDir.deleteRecursively()
            }
        }
    }
}
