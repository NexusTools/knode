@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.emptyJsObject
import com.nexustools.knode.aitooling.js.internal.toCore
import com.nexustools.knode.aitooling.js.internal.toJs
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.js.JsBinaryValueCodec
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("AppConfig")
class JsAppConfig(
    val activeProvider: String = "",
    val openai: JsOpenAIConfig = JsOpenAIConfig(),
    val claude: JsClaudeConfig = JsClaudeConfig(),
    val gemini: JsGeminiConfig = JsGeminiConfig(),
    val grok: JsGrokConfig = JsGrokConfig(),
    val customOpenAI: JsCustomProviderSelection = JsCustomProviderSelection(),
    val customClaude: JsCustomProviderSelection = JsCustomProviderSelection(),
    val customOpenAITargets: Array<JsCustomTargetEntry> = emptyArray(),
    val customClaudeTargets: Array<JsCustomTargetEntry> = emptyArray(),
    val lmStudioTarget: JsCustomTargetEntry = AppConfig.DEFAULT_LM_STUDIO_TARGET.toJs(),
    val lmStudioModelContextSizes: dynamic = emptyJsObject(),
    val customPricing: dynamic = emptyJsObject(),
    val openProjects: Array<JsSavedProjectSession> = emptyArray(),
    val defaultReasoningLevel: JsAiReasoningLevel = JsAiReasoningLevel.MEDIUM,
    val extra: dynamic = emptyJsObject()
) {
    fun activeProviderType(): JsProviderType? = JsProviderType.fromWireId(activeProvider)

    fun toPlainObject(): dynamic = JsBinaryValueCodec.fromBinaryValue(toCore().toBinaryValue())

    fun toJson(): String = BinaryObjectCodec.valueToJson(toCore().toBinaryValue())

    companion object {
        @JsStatic
        val DEFAULT_LM_STUDIO_TARGET: JsCustomTargetEntry = AppConfig.DEFAULT_LM_STUDIO_TARGET.toJs()

        @JsStatic
        fun fromPlainObject(value: dynamic): JsAppConfig =
            AppConfig.fromBinaryValue(JsBinaryValueCodec.toBinaryValue(value)).toJs()
    }
}
