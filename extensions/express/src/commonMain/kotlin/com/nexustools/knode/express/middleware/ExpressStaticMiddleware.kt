package com.nexustools.knode.express.middleware

import com.nexustools.knode.express.ExpressException
import com.nexustools.knode.express.ExpressMiddleware
import com.nexustools.knode.express.ExpressMimeTypes
import com.nexustools.knode.express.ExpressNext
import com.nexustools.knode.express.ExpressRequest
import com.nexustools.knode.express.ExpressResponse
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath

/**
 * Serves static files from [rootDir] with MIME type detection, ETag, `Last-Modified`,
 * `If-None-Match` (304), `Range` (206), and strict canonical `realpathSync` confinement.
 */
class ExpressStaticMiddleware(
    private val rootDir: String,
    private val options: ExpressStaticOptions = ExpressStaticOptions(),
) : ExpressMiddleware {
    private val canonicalRoot: String by lazy {
        KNodeFs.realpathSync(rootDir)
    }

    override suspend fun handle(req: ExpressRequest, res: ExpressResponse, next: ExpressNext) {
        if (req.method != "GET" && req.method != "HEAD") {
            if (options.fallthrough) {
                next(null)
            } else {
                res.status(405)
                res.set("Allow", "GET, HEAD")
                res.send("")
            }
            return
        }

        val relativePath = req.path.trimStart('/')
        if (relativePath.contains('\u0000')) {
            throw ExpressException(message = "Null byte in path", statusCode = 400)
        }

        val segments = relativePath.split('/').filter { it.isNotEmpty() }
        if (segments.any { it.startsWith('.') }) {
            when (options.dotfiles) {
                "deny" -> {
                    res.status(403).send("Forbidden")
                    return
                }
                "ignore" -> {
                    if (options.fallthrough) next(null) else res.status(404).send("Not Found")
                    return
                }
            }
        }

        val candidate = KNodePath.join(canonicalRoot, relativePath)
        val resolvedPath = resolveFile(candidate)
        if (resolvedPath == null) {
            if (options.fallthrough) {
                next(null)
            } else {
                res.status(404).send("Not Found")
            }
            return
        }

        val realPath = try {
            KNodeFs.realpathSync(resolvedPath)
        } catch (_: Throwable) {
            if (options.fallthrough) next(null) else res.status(404).send("Not Found")
            return
        }

        // Strict canonical confinement against path traversal / symlink escapes.
        if (!isInsideRoot(realPath, canonicalRoot)) {
            res.status(403).send("Forbidden")
            return
        }

        val stat = KNodeFs.statSync(realPath)
        if (!stat.isFile) {
            if (options.fallthrough) next(null) else res.status(404).send("Not Found")
            return
        }

        val fileSize = stat.size
        val mtimeMs = stat.mtimeMs
        val etagValue = "\"${fileSize.toString(16)}-${mtimeMs.toLong().toString(16)}\""

        res.set("Content-Type", ExpressMimeTypes.lookup(realPath))
        if (options.etag) {
            res.set("ETag", etagValue)
        }
        if (options.lastModified) {
            res.set("Last-Modified", mtimeMs.toLong().toString())
        }
        if (options.maxAgeMs > 0L) {
            res.set("Cache-Control", "public, max-age=${options.maxAgeMs / 1000L}")
        } else {
            res.set("Cache-Control", "public, max-age=0")
        }
        res.set("Accept-Ranges", "bytes")

        val ifNoneMatch = req.get("if-none-match")
        if (options.etag && ifNoneMatch != null && ifNoneMatch.split(',').any { it.trim() == etagValue || it.trim() == "*" }) {
            res.status(304).send("")
            return
        }

        val allBytes = KNodeFs.readFileSync(realPath).toByteArray()
        val rangeHeader = req.get("range")
        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val rangeSpec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val parsed = parseRange(rangeSpec, allBytes.size.toLong())
            if (parsed == null) {
                res.status(416)
                res.set("Content-Range", "bytes */${allBytes.size}")
                res.send("")
                return
            }
            val (start, end) = parsed
            val slice = if (req.method == "HEAD") ByteArray(0) else allBytes.copyOfRange(start.toInt(), (end + 1).toInt())
            res.status(206)
            res.set("Content-Range", "bytes $start-$end/${allBytes.size}")
            res.set("Content-Length", (end - start + 1).toString())
            res.send(slice)
            return
        }

        res.status(200)
        res.set("Content-Length", allBytes.size.toString())
        if (req.method == "HEAD") {
            res.send(ByteArray(0))
        } else {
            res.send(allBytes)
        }
    }

    private fun resolveFile(candidate: String): String? {
        if (!KNodeFs.existsSync(candidate)) return null
        val stat = KNodeFs.statSync(candidate)
        if (stat.isFile) return candidate
        if (stat.isDirectory) {
            for (indexFile in options.index) {
                val indexCandidate = KNodePath.join(candidate, indexFile)
                if (KNodeFs.existsSync(indexCandidate) && KNodeFs.statSync(indexCandidate).isFile) {
                    return indexCandidate
                }
            }
        }
        return null
    }

    private fun isInsideRoot(target: String, root: String): Boolean {
        val normTarget = KNodePath.normalize(target).replace('\\', '/')
        val normRoot = KNodePath.normalize(root).replace('\\', '/').trimEnd('/')
        return normTarget == normRoot || normTarget.startsWith("$normRoot/")
    }

    private fun parseRange(spec: String, totalSize: Long): Pair<Long, Long>? {
        val dashIndex = spec.indexOf('-')
        if (dashIndex < 0) return null
        val startStr = spec.substring(0, dashIndex).trim()
        val endStr = spec.substring(dashIndex + 1).trim()
        if (totalSize <= 0L) return null

        return if (startStr.isEmpty()) {
            val suffix = endStr.toLongOrNull() ?: return null
            if (suffix <= 0L) return null
            val start = (totalSize - suffix).coerceAtLeast(0L)
            start to (totalSize - 1L)
        } else {
            val start = startStr.toLongOrNull() ?: return null
            val end = if (endStr.isEmpty()) totalSize - 1L else (endStr.toLongOrNull() ?: return null)
            if (start < 0L || start >= totalSize || end < start) return null
            start to end.coerceAtMost(totalSize - 1L)
        }
    }
}
