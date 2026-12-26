@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.engine.EngineQueue
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toCore
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("EngineQueue")
class JsEngineQueue(provider: JsBaseAIProvider) {
    private val delegate: EngineQueue = EngineQueue(provider.coreDelegate)

    fun setProvider(provider: JsBaseAIProvider) {
        delegate.setProvider(provider.coreDelegate)
    }

    fun prompt(
        history: Array<JsChatHistoryItem>,
        promptText: String
    ): Promise<String> = jsPromise {
        delegate.prompt(history.map { it.toCore() }, promptText)
    }
}
