package com.nexustools.knode.modules.fs

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsStats
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths

internal interface AndroidFsOsAdapter {
    fun chmod(path: String, mode: Int)
    fun chmodBestEffort(path: String, mode: Int)
    fun access(path: String, mode: Int)
    fun stat(path: String): KNodeFsStats
    fun lstat(path: String): KNodeFsStats
    fun mkdir(path: String, mode: Int)
    fun unlink(path: String)
    fun rename(oldPath: String, newPath: String)
    fun symlink(target: String, path: String)
    fun readlink(path: String): String
    fun chown(path: String, uid: Int, gid: Int)
}

internal fun createDefaultAndroidFsOsAdapter(): AndroidFsOsAdapter {
    val isDalvik = System.getProperty("java.vm.name")?.equals("Dalvik", ignoreCase = true) == true
    return if (isDalvik) FrameworkAndroidFsOsAdapter else HostJvmAndroidFsOsAdapter
}

private object FrameworkAndroidFsOsAdapter : AndroidFsOsAdapter {
    override fun chmod(path: String, mode: Int) {
        try {
            Os.chmod(path, mode)
        } catch (err: ErrnoException) {
            throw mapErrnoException("chmod", err, path)
        }
    }

    override fun chmodBestEffort(path: String, mode: Int) {
        try {
            Os.chmod(path, mode)
        } catch (err: ErrnoException) {
            when (err.errno) {
                OsConstants.EPERM,
                OsConstants.EACCES,
                OsConstants.EROFS,
                OsConstants.ENOSYS,
                OsConstants.EINVAL,
                OsConstants.EOPNOTSUPP,
                OsConstants.ENOTSUP -> return
                else -> throw mapErrnoException("chmod", err, path)
            }
        }
    }

    override fun access(path: String, mode: Int) {
        try {
            val osMode = if (mode == KNodeFsConstants.F_OK) {
                OsConstants.F_OK
            } else {
                var m = 0
                if ((mode and KNodeFsConstants.R_OK) != 0) m = m or OsConstants.R_OK
                if ((mode and KNodeFsConstants.W_OK) != 0) m = m or OsConstants.W_OK
                if ((mode and KNodeFsConstants.X_OK) != 0) m = m or OsConstants.X_OK
                m
            }
            if (!Os.access(path, osMode)) {
                throw KNodeSystemException("EACCES", -13, "access", path = path)
            }
        } catch (err: ErrnoException) {
            throw mapErrnoException("access", err, path)
        }
    }

    override fun stat(path: String): KNodeFsStats {
        return try {
            fromStructStat(Os.stat(path))
        } catch (err: ErrnoException) {
            throw mapErrnoException("stat", err, path)
        }
    }

    override fun lstat(path: String): KNodeFsStats {
        return try {
            fromStructStat(Os.lstat(path))
        } catch (err: ErrnoException) {
            throw mapErrnoException("lstat", err, path)
        }
    }

    override fun mkdir(path: String, mode: Int) {
        try {
            Os.mkdir(path, mode)
        } catch (err: ErrnoException) {
            throw mapErrnoException("mkdir", err, path)
        }
    }

    override fun unlink(path: String) {
        try {
            val st = Os.lstat(path)
            if (OsConstants.S_ISDIR(st.st_mode)) {
                throw KNodeSystemException("EPERM", -1, "unlink", path = path)
            }
            Os.remove(path)
        } catch (err: ErrnoException) {
            throw mapErrnoException("unlink", err, path)
        }
    }

    override fun rename(oldPath: String, newPath: String) {
        try {
            Os.rename(oldPath, newPath)
        } catch (err: ErrnoException) {
            throw mapErrnoException("rename", err, oldPath)
        }
    }

    override fun symlink(target: String, path: String) {
        try {
            Os.symlink(target, path)
        } catch (err: ErrnoException) {
            throw mapErrnoException("symlink", err, path)
        }
    }

    override fun readlink(path: String): String {
        return try {
            Os.readlink(path)
        } catch (err: ErrnoException) {
            throw mapErrnoException("readlink", err, path)
        }
    }

    override fun chown(path: String, uid: Int, gid: Int) {
        try {
            Os.chown(path, uid, gid)
        } catch (err: ErrnoException) {
            throw mapErrnoException("chown", err, path)
        }
    }

    private fun fromStructStat(st: StructStat): KNodeFsStats {
        val m = st.st_mode
        return KNodeFsStats(
            isFile = OsConstants.S_ISREG(m),
            isDirectory = OsConstants.S_ISDIR(m),
            isSymbolicLink = OsConstants.S_ISLNK(m),
            isBlockDevice = OsConstants.S_ISBLK(m),
            isCharacterDevice = OsConstants.S_ISCHR(m),
            isFifo = OsConstants.S_ISFIFO(m),
            isSocket = OsConstants.S_ISSOCK(m),
            dev = st.st_dev,
            mode = m,
            nlink = st.st_nlink,
            uid = st.st_uid,
            gid = st.st_gid,
            rdev = st.st_rdev,
            size = st.st_size,
            blksize = st.st_blksize,
            blocks = st.st_blocks,
            atimeMs = st.st_atime * 1000.0,
            mtimeMs = st.st_mtime * 1000.0,
            ctimeMs = st.st_ctime * 1000.0,
            birthtimeMs = st.st_ctime * 1000.0
        )
    }

    private fun mapErrnoException(syscall: String, err: ErrnoException, path: String): KNodeSystemException {
        val code = when (err.errno) {
            OsConstants.ENOENT -> "ENOENT"
            OsConstants.EEXIST -> "EEXIST"
            OsConstants.EACCES -> "EACCES"
            OsConstants.EPERM -> "EPERM"
            OsConstants.ENOTDIR -> "ENOTDIR"
            OsConstants.EISDIR -> "EISDIR"
            OsConstants.EINVAL -> "EINVAL"
            else -> "POSIX_${err.errno}"
        }
        return KNodeSystemException(
            code = code,
            errno = -err.errno,
            syscall = syscall,
            path = path,
            message = err.message ?: "$syscall failed ($code)",
            cause = err
        )
    }
}

private object HostJvmAndroidFsOsAdapter : AndroidFsOsAdapter {
    override fun chmod(path: String, mode: Int) {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "chmod", path = path)
        f.setWritable((mode and 0x80) != 0)
        f.setReadable((mode and 0x100) != 0)
        f.setExecutable((mode and 0x40) != 0)
    }

    override fun chmodBestEffort(path: String, mode: Int) {
        val f = File(path)
        if (f.exists()) {
            f.setWritable((mode and 0x80) != 0)
            f.setReadable((mode and 0x100) != 0)
            f.setExecutable((mode and 0x40) != 0)
        }
    }

    override fun access(path: String, mode: Int) {
        val f = File(path)
        if (!f.exists()) throw KNodeSystemException("ENOENT", -2, "access", path = path)
        if ((mode and KNodeFsConstants.R_OK) != 0 && !f.canRead()) throw KNodeSystemException("EACCES", -13, "access", path = path)
        if ((mode and KNodeFsConstants.W_OK) != 0 && !f.canWrite()) throw KNodeSystemException("EACCES", -13, "access", path = path)
        if ((mode and KNodeFsConstants.X_OK) != 0 && !f.canExecute()) throw KNodeSystemException("EACCES", -13, "access", path = path)
    }

    override fun stat(path: String): KNodeFsStats = fileStats(File(path), followLinks = true)

    override fun lstat(path: String): KNodeFsStats = fileStats(File(path), followLinks = false)

    override fun mkdir(path: String, mode: Int) {
        val f = File(path)
        if (f.exists()) throw KNodeSystemException("EEXIST", -17, "mkdir", path = path)
        if (!f.mkdir()) throw KNodeSystemException("ENOENT", -2, "mkdir", path = path)
    }

    override fun unlink(path: String) {
        val p = Paths.get(path)
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) {
            throw KNodeSystemException("ENOENT", -2, "unlink", path = path)
        }
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
            throw KNodeSystemException("EPERM", -1, "unlink", path = path)
        }
        try {
            Files.delete(p)
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("unlink", err, path)
        }
    }

    override fun rename(oldPath: String, newPath: String) {
        val src = File(oldPath)
        if (!src.exists()) throw KNodeSystemException("ENOENT", -2, "rename", path = oldPath)
        if (!src.renameTo(File(newPath))) throw KNodeSystemException("EIO", -5, "rename", path = oldPath)
    }

    override fun symlink(target: String, path: String) {
        try {
            Files.createSymbolicLink(Paths.get(path), Paths.get(target))
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("symlink", err, path)
        }
    }

    override fun readlink(path: String): String {
        return try {
            Files.readSymbolicLink(Paths.get(path)).toString()
        } catch (err: IOException) {
            throw JvmCommonFsSupport.mapIoException("readlink", err, path)
        }
    }

    override fun chown(path: String, uid: Int, gid: Int) {
        if (!File(path).exists()) {
            throw KNodeSystemException("ENOENT", -2, "chown", path = path)
        }
    }

    private fun fileStats(f: File, followLinks: Boolean): KNodeFsStats {
        val p = f.toPath()
        val isSym = Files.isSymbolicLink(p)
        val exists = if (followLinks) Files.exists(p) else Files.exists(p, LinkOption.NOFOLLOW_LINKS)
        if (!exists) throw KNodeSystemException("ENOENT", -2, if (followLinks) "stat" else "lstat", path = f.path)
        val isDir = if (followLinks) f.isDirectory else (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS) && !isSym)
        val isFile = if (followLinks) f.isFile else (Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS) && !isSym)
        val typeBits = when {
            !followLinks && isSym -> 0xA000
            isDir -> 0x4000
            else -> 0x8000
        }
        var perm = 0
        if (f.canRead()) perm = perm or 0x124
        if (f.canWrite()) perm = perm or 0x92
        if (f.canExecute() || isDir) perm = perm or 0x49
        val mtime = f.lastModified().toDouble()
        return KNodeFsStats(
            isFile = isFile,
            isDirectory = isDir,
            isSymbolicLink = !followLinks && isSym,
            mode = typeBits or perm,
            size = if (isFile) f.length() else 0L,
            atimeMs = mtime,
            mtimeMs = mtime,
            ctimeMs = mtime,
            birthtimeMs = mtime
        )
    }
}
