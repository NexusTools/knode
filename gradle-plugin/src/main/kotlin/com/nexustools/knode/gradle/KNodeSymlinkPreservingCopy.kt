package com.nexustools.knode.gradle

import org.gradle.api.GradleException
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * File copy utilities that preserve POSIX symbolic links inside shared library staging directories
 * and safely remove stale binaries without traversing symlinks or Windows directory junctions.
 */
object KNodeSymlinkPreservingCopy {
    /**
     * Deletes [path] without following symbolic links or NTFS directory junctions/reparse points.
     */
    fun deletePathNoFollow(path: Path) {
        val attrs = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return
        }
        if (attrs.isSymbolicLink || attrs.isOther || !attrs.isDirectory) {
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
     * Copies [src] to [dst] while preserving symlinks relative to [sourceRoot], never traversing
     * directory junctions/reparse points, and optionally setting executable permissions on binaries.
     */
    fun copyEntryPreservingSymlinks(
        src: File,
        dst: File,
        sourceRoot: File? = null,
        setExecutableOnBinaries: Boolean = false
    ) {
        val srcPath = src.toPath()
        val dstPath = dst.toPath()
        val srcAttrs = Files.readAttributes(srcPath, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        dstPath.parent?.let { Files.createDirectories(it) }
        deletePathNoFollow(dstPath)

        if (srcAttrs.isSymbolicLink) {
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

        if (srcAttrs.isOther) {
            throw GradleException(
                "Refusing to traverse non-directory junction/reparse entry during staging copy: ${src.absolutePath}"
            )
        }

        if (srcAttrs.isDirectory) {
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
