@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.AiConfigStorage
import com.nexustools.knode.aitooling.config.AiSecretStore
import com.nexustools.knode.aitooling.config.ConfigManager
import com.nexustools.knode.aitooling.config.FsAiConfigStorage
import com.nexustools.knode.aitooling.config.PlainConfigSecretStore
import com.nexustools.knode.aitooling.config.getDefaultOSConfigDir
import com.nexustools.knode.aitooling.js.internal.JsAiBridge
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

@JsExport
@JsName("ConfigManager")
class JsConfigManager(
    storage: JsAiConfigStorage? = null,
    secretStore: JsAiSecretStore? = null
) {
    internal val delegate: ConfigManager = ConfigManager(
        storage = toCoreStorage(storage),
        secretStore = toCoreSecretStore(secretStore)
    )

    fun load(): Promise<JsAppConfig> = jsPromise {
        delegate.load().toJs()
    }

    fun save(): Promise<Unit> = jsPromise {
        delegate.save()
    }

    fun getConfig(): JsAppConfig = delegate.getConfig().toJs()

    fun updateConfig(patchOrConfig: dynamic): Promise<JsAppConfig> = jsPromise {
        when {
            patchOrConfig is JsAppConfig -> delegate.updateConfig((patchOrConfig as JsAppConfig).toCore()).toJs()
            jsTypeOf(patchOrConfig) == "function" -> {
                val transform = patchOrConfig.unsafeCast<(JsAppConfig) -> JsAppConfig>()
                delegate.updateConfig { cur -> transform(cur.toJs()).toCore() }.toJs()
            }
            else -> {
                val patchMap = JsAiBridge.toPatchMap(patchOrConfig)
                delegate.updateConfig(patchMap).toJs()
            }
        }
    }

    companion object {
        @JsStatic
        fun fromDirectory(
            configDirectory: String,
            secretStore: JsAiSecretStore? = null
        ): JsConfigManager = JsConfigManager(
            storage = JsFsAiConfigStorage(configDirectory),
            secretStore = secretStore
        )

        private fun toCoreStorage(storage: JsAiConfigStorage?): AiConfigStorage {
            if (storage == null || jsTypeOf(storage) == "undefined") {
                return FsAiConfigStorage(getDefaultOSConfigDir())
            }
            if (storage is JsFsAiConfigStorage) {
                return (storage as JsFsAiConfigStorage).delegate
            }
            return object : AiConfigStorage {
                override suspend fun readText(): String? {
                    val d = storage.asDynamic()
                    if (jsTypeOf(d.readText) != "function") return null
                    val res = JsAiBridge.awaitDynamic(d.readText())
                    return if (res == null || jsTypeOf(res) == "undefined") null else res as String
                }

                override suspend fun writeText(content: String) {
                    val d = storage.asDynamic()
                    if (jsTypeOf(d.writeText) == "function") {
                        JsAiBridge.awaitDynamic(d.writeText(content))
                    }
                }
            }
        }

        private fun toCoreSecretStore(secretStore: JsAiSecretStore?): AiSecretStore {
            if (secretStore == null || jsTypeOf(secretStore) == "undefined") {
                return PlainConfigSecretStore()
            }
            if (secretStore is JsPlainConfigSecretStore) {
                return (secretStore as JsPlainConfigSecretStore).delegate
            }
            return object : AiSecretStore {
                override suspend fun get(account: String): String? {
                    val d = secretStore.asDynamic()
                    if (jsTypeOf(d.get) != "function") return null
                    val res = JsAiBridge.awaitDynamic(d.get(account))
                    return if (res == null || jsTypeOf(res) == "undefined") null else res as String
                }

                override suspend fun set(account: String, secret: String) {
                    val d = secretStore.asDynamic()
                    if (jsTypeOf(d.set) == "function") {
                        JsAiBridge.awaitDynamic(d.set(account, secret))
                    }
                }

                override suspend fun delete(account: String) {
                    val d = secretStore.asDynamic()
                    if (jsTypeOf(d.delete) == "function") {
                        JsAiBridge.awaitDynamic(d.delete(account))
                    }
                }
            }
        }
    }
}
