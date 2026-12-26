package com.nexustools.knode.aitooling.internal

import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.api.KNodeHttpsModule
import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.api.KNodeUrlModule
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.crypto.KNodeCrypto
import com.nexustools.knode.modules.fetch.KNodeFetch
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.https.KNodeHttps
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.modules.url.KNodeUrl
import com.nexustools.knode.nulllogger.NullLogger
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry

/**
 * Shared KNode built-in module and logger accessor for `:extensions:aitooling:*` modules.
 */
object KNodeModuleAccess {
    val logger: NullLogger = NullLogger("aitooling")

    fun fetch(): KNodeFetchModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.FETCH) as? KNodeFetchModule) ?: KNodeFetch

    fun http(): KNodeHttpModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.HTTP) as? KNodeHttpModule) ?: KNodeHttp

    fun https(): KNodeHttpsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.HTTPS) as? KNodeHttpsModule) ?: KNodeHttps

    fun fs(): KNodeFsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.FS) as? KNodeFsModule) ?: KNodeFs

    fun path(): KNodePathModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.PATH) as? KNodePathModule) ?: KNodePath

    fun os(): KNodeOsModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.OS) as? KNodeOsModule) ?: KNodeOs

    fun crypto(): KNodeCryptoModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.CRYPTO) as? KNodeCryptoModule) ?: KNodeCrypto

    fun url(): KNodeUrlModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.URL) as? KNodeUrlModule) ?: KNodeUrl

    fun nowMillis(): Long = KNodeEventLoop.current().hook.currentTimeMillis()
}
