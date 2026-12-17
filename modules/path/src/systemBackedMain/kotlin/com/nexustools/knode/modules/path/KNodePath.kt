package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath

/**
 * Native/JVM `node:path` implementation statically bound to [hostPathEngine] without per-call locking.
 */
actual object KNodePath : KNodePathModule {
    private val fastEngine: FastPathEngine = hostPathEngine as FastPathEngine

    override val posix: KNodePathModule
        get() = PosixPathEngine

    override val win32: KNodePathModule
        get() = Win32PathEngine

    internal actual fun selectEngine(platform: String): KNodePathModule =
        if (platform == "win32") Win32PathEngine else PosixPathEngine

    override val sep: String
        get() = hostPathEngine.sep

    override val delimiter: String
        get() = hostPathEngine.delimiter

    override fun resolve(vararg paths: String): String = hostPathEngine.resolve(*paths)

    override fun normalize(path: String): String = hostPathEngine.normalize(path)

    override fun isAbsolute(path: String): Boolean = hostPathEngine.isAbsolute(path)

    actual fun join(a: String, b: String): String = fastEngine.join(a, b)

    actual fun join(a: String, b: String, c: String): String = fastEngine.join(a, b, c)

    override fun join(vararg paths: String): String = hostPathEngine.join(*paths)

    override fun relative(from: String, to: String): String = hostPathEngine.relative(from, to)

    override fun toNamespacedPath(path: String): String = hostPathEngine.toNamespacedPath(path)

    override fun dirname(path: String): String = hostPathEngine.dirname(path)

    override fun basename(path: String, suffix: String?): String = hostPathEngine.basename(path, suffix)

    override fun extname(path: String): String = hostPathEngine.extname(path)

    override fun parse(path: String): KNodeParsedPath = hostPathEngine.parse(path)

    override fun format(pathObject: KNodeParsedPath): String = hostPathEngine.format(pathObject)

    override fun matchesGlob(path: String, pattern: String): Boolean =
        hostPathEngine.matchesGlob(path, pattern)
}
