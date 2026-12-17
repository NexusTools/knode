package com.nexustools.knode.modules.path

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * JS/Wasm `node:path` entry point delegating to the registered Node.js or Web implementation
 * when installed, falling back to [hostPathEngine].
 */
actual object KNodePath : KNodePathModule {
    private val fallbackFastEngine: FastPathEngine = hostPathEngine as FastPathEngine

    override val posix: KNodePathModule
        get() = registeredOrNull()?.posix ?: PosixPathEngine

    override val win32: KNodePathModule
        get() = registeredOrNull()?.win32 ?: Win32PathEngine

    internal actual fun selectEngine(platform: String): KNodePathModule =
        if (platform == "win32") Win32PathEngine else PosixPathEngine

    private fun registeredOrNull(): KNodePathModule? {
        val loaded = KNodeModuleRegistry.getFastOrNull(KNodeModuleId.PATH)
            ?: KNodeModuleRegistry.getOrNull(KNodeModuleId.PATH)
        return if (loaded != null && loaded !== this) loaded as KNodePathModule else null
    }

    private fun activeEngine(): KNodePathModule = registeredOrNull() ?: hostPathEngine

    override val sep: String
        get() = activeEngine().sep

    override val delimiter: String
        get() = activeEngine().delimiter

    override fun resolve(vararg paths: String): String = activeEngine().resolve(*paths)

    override fun normalize(path: String): String = activeEngine().normalize(path)

    override fun isAbsolute(path: String): Boolean = activeEngine().isAbsolute(path)

    actual fun join(a: String, b: String): String {
        val reg = registeredOrNull()
        return if (reg != null) reg.join(a, b) else fallbackFastEngine.join(a, b)
    }

    actual fun join(a: String, b: String, c: String): String {
        val reg = registeredOrNull()
        return if (reg != null) reg.join(a, b, c) else fallbackFastEngine.join(a, b, c)
    }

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
