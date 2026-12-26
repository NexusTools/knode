@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName

@JsExport
@JsName("AiStreamClientHostContext")
interface JsAiStreamClientHostContext {
    val configManager: JsConfigManager?
        get() = null

    fun getClientConfig(): JsMultiProviderClientConfig =
        configManager?.getConfig()?.let { JsMultiProviderClientConfig.fromAppConfig(it) }
            ?: JsMultiProviderClientConfig()
}
