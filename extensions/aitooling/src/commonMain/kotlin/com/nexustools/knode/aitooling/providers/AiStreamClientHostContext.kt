package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.config.ConfigManager

/**
 * Host context contract consumed by [AbstractAiStreamClient] and [LmStudioAiClient].
 */
interface AiStreamClientHostContext {
    val configManager: ConfigManager?
        get() = null

    fun getClientConfig(): MultiProviderClientConfig =
        configManager?.getConfig()?.let { MultiProviderClientConfig.fromAppConfig(it) }
            ?: MultiProviderClientConfig()
}
