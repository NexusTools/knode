package com.nexustools.knode.aitooling.config

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.model.KNodeFsMkdirOptions

/**
 * Filesystem-backed [AiConfigStorage] persisting `config.json` inside [configDir] via `KNode.fs`.
 */
class FsAiConfigStorage(
    private val configDir: String,
    private val fsModule: KNodeFsModule = KNodeModuleAccess.fs(),
    private val pathModule: KNodePathModule = KNodeModuleAccess.path()
) : AiConfigStorage {
    val configPath: String = pathModule.join(configDir, "config.json")

    override suspend fun readText(): String? {
        if (!fsModule.existsSync(configPath)) {
            return null
        }
        return fsModule.readTextFile(configPath).await()
    }

    override suspend fun writeText(content: String) {
        if (!fsModule.existsSync(configDir)) {
            fsModule.mkdir(configDir, KNodeFsMkdirOptions(recursive = true)).await()
        }
        fsModule.writeTextFile(configPath, content).await()
    }
}
