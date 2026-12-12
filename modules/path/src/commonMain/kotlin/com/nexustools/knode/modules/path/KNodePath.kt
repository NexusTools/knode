package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Built-in `node:path` module implementation adapting POSIX or Win32 semantics to the host platform.
 */
object KNodePath : KNodePathModule {
    override val posix: KNodePathModule
        get() = PosixPathEngine

    override val win32: KNodePathModule
        get() = Win32PathEngine

    internal fun selectEngine(platform: String, cwdProvider: () -> String): KNodePathModule {
        if (platform == "win32") return Win32PathEngine
        if (platform == "android") {
            val cwd = cwdProvider()
            if (cwd.isNotEmpty() && !cwd.startsWith('/') && Win32PathEngine.isAbsolute(cwd)) {
                return Win32PathEngine
            }
        }
        return PosixPathEngine
    }

    private fun activeEngine(): KNodePathModule =
        selectEngine(KNodeProcess.platform, KNodeProcess::cwd)

    override val sep: String
        get() = activeEngine().sep

    override val delimiter: String
        get() = activeEngine().delimiter

    override fun resolve(vararg paths: String): String = activeEngine().resolve(*paths)

    override fun normalize(path: String): String = activeEngine().normalize(path)

    override fun isAbsolute(path: String): Boolean = activeEngine().isAbsolute(path)

    override fun join(vararg paths: String): String = activeEngine().join(*paths)

    override fun relative(from: String, to: String): String = activeEngine().relative(from, to)

    override fun toNamespacedPath(path: String): String = activeEngine().toNamespacedPath(path)

    override fun dirname(path: String): String = activeEngine().dirname(path)

    override fun basename(path: String, suffix: String?): String = activeEngine().basename(path, suffix)

    override fun extname(path: String): String = activeEngine().extname(path)

    override fun parse(path: String): KNodeParsedPath = activeEngine().parse(path)

    override fun format(pathObject: KNodeParsedPath): String = activeEngine().format(pathObject)

    override fun matchesGlob(path: String, pattern: String): Boolean =
        activeEngine().matchesGlob(path, pattern)
}
