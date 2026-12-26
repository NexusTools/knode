@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge.emptyJsObject
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("MultiProviderClientConfig")
class JsMultiProviderClientConfig(
    val activeProvider: String? = null,
    val lmStudioUrl: String? = null,
    val aiModel: String? = null,
    val openaiApiKey: String? = null,
    val openaiModel: String? = null,
    val claudeApiKey: String? = null,
    val claudeModel: String? = null,
    val geminiApiKey: String? = null,
    val geminiModel: String? = null,
    val grokApiKey: String? = null,
    val grokModel: String? = null,
    val customOpenAiBaseUrl: String? = null,
    val customOpenAiApiKey: String? = null,
    val customOpenAiModel: String? = null,
    val customClaudeBaseUrl: String? = null,
    val customClaudeApiKey: String? = null,
    val customClaudeModel: String? = null,
    val extra: dynamic = emptyJsObject()
) {
    companion object {
        @JsStatic
        fun fromAppConfig(config: JsAppConfig): JsMultiProviderClientConfig =
            MultiProviderClientConfig.fromAppConfig(config.toCore()).toJs()
    }
}
