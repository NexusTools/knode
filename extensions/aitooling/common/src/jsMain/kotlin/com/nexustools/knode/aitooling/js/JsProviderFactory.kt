@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ProviderFactory
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

private class WrappedCoreBaseAIProvider(
    override val coreDelegate: BaseAIProvider
) : JsBaseAIProvider() {
    override val providerId: String
        get() = coreDelegate.providerId

    override val model: String
        get() = coreDelegate.model

    override fun prompt(
        history: Array<JsChatHistoryItem>,
        userPrompt: String,
        options: JsProviderPromptOptions?
    ): Promise<JsProviderResponse> = jsPromise {
        coreDelegate.prompt(history.map { it.toCore() }, userPrompt, options?.toCore()).toJs()
    }

    override fun promptStream(
        history: Array<JsChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: JsProviderPromptOptions?
    ): Promise<JsProviderResponse> = jsPromise {
        coreDelegate.promptStream(history.map { it.toCore() }, userPrompt, onToken, options?.toCore()).toJs()
    }
}

@JsExport
@JsName("ProviderFactory")
class JsProviderFactory private constructor() {
    companion object {
        @JsStatic
        fun registerCustomProvider(adapter: JsCustomAiServiceAdapter) {
            JsAiProviderRegistry.registerProvider(adapter)
        }

        @JsStatic
        fun unregisterCustomProvider(providerId: String): Boolean =
            JsAiProviderRegistry.unregisterProvider(providerId)

        @JsStatic
        fun getRegisteredCustomProviders(): Array<JsCustomAiServiceAdapter> =
            JsAiProviderRegistry.getAllProviders()

        @JsStatic
        fun createProvider(
            config: JsAppConfig
        ): JsBaseAIProvider {
            val core = ProviderFactory.createProvider(
                config = config.toCore()
            )
            return wrapCoreProvider(core)
        }

        internal fun wrapCoreProvider(provider: BaseAIProvider): JsBaseAIProvider =
            WrappedCoreBaseAIProvider(provider)
    }
}
