package com.nexustools.knode.gradle

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * File copy utilities that preserve POSIX symbolic links inside shared library staging directories
 * and safely remove stale binaries without traversing symlinks.
 */
object KNodeSymlinkPreservingCopy {
    /**
     * Deletes [path] without following symbolic links.
     */
    fun deletePathNoFollow(path: Path) {
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            return
        }
        if (Files.isSymbolicLink(path) || !Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.deleteIfExists(path)
            return
        }
        Files.list(path).use { stream ->
            for (child in stream) {
                deletePathNoFollow(child)
            }
        }
        Files.deleteIfExists(path)
    }

    /**
     * Copies [src] to [dst] while preserving symlinks relative to [sourceRoot] and optionally setting
     * executable permissions on regular non-Windows shared library binaries.
     */
    fun copyEntryPreservingSymlinks(
        src: File,
        dst: File,
        sourceRoot: File? = null,
        setExecutableOnBinaries: Boolean = false
    ) {
        val srcPath = src.toPath()
        val dstPath = dst.toPath()
        dstPath.parent?.let { Files.createDirectories(it) }
        deletePathNoFollow(dstPath)

        if (Files.isSymbolicLink(srcPath)) {
            val rawTarget = Files.readSymbolicLink(srcPath)
            val resolvedTarget = if (sourceRoot != null && rawTarget.isAbsolute) {
                val rootPath = sourceRoot.toPath().toAbsolutePath().normalize()
                val normalized = rawTarget.toAbsolutePath().normalize()
                if (normalized.startsWith(rootPath)) {
                    rootPath.relativize(normalized)
                } else {
                    rawTarget
                }
            } else {
                rawTarget
            }
            Files.createSymbolicLink(dstPath, resolvedTarget)
            return
        }

        if (Files.isDirectory(srcPath, LinkOption.NOFOLLOW_LINKS)) {
            Files.createDirectories(dstPath)
            src.listFiles()?.forEach { child ->
                copyEntryPreservingSymlinks(
                    src = child,
                    dst = File(dst, child.name),
                    sourceRoot = sourceRoot,
                    setExecutableOnBinaries = setExecutableOnBinaries
                )
            }
            return
        }

        Files.copy(srcPath, dstPath, StandardCopyOption.REPLACE_EXISTING)
        if (setExecutableOnBinaries) {
            dst.setExecutable(true, false)
        }
    }
}
