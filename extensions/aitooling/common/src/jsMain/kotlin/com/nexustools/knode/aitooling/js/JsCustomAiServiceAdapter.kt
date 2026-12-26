@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("CustomAiServiceAdapter")
interface JsCustomAiServiceAdapter {
    val providerId: String
    val displayName: String
    val defaultModel: String?
        get() = null
    val defaultBaseUrl: String?
        get() = null
    val requiresApiKey: Boolean
        get() = false
    val supportsBaseUrl: Boolean
        get() = false
    val fallbackModels: Array<JsModelInfo>
        get() = emptyArray()

    fun createProvider(
        config: JsAppConfig
    ): JsBaseAIProvider? = null

    fun fetchModels(
        apiKey: String? = null,
        baseUrl: String? = null,
        config: JsMultiProviderClientConfig? = null
    ): Promise<Array<JsModelInfo>?> = Promise.resolve<Array<JsModelInfo>?>(null)

    fun streamToolChatCompletion(
        payload: JsAiStreamRequestPayload,
        config: JsMultiProviderClientConfig,
        onEvent: (JsAiStreamEvent) -> Unit,
        signal: dynamic = null
    ): Promise<Boolean> = Promise.resolve<Boolean>(false)
}
