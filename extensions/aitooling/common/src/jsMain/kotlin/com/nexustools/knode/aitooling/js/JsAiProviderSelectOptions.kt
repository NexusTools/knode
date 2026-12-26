@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.session.AiProviderSelectOptions
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("AiProviderSelectOptions")
class JsAiProviderSelectOptions private constructor() {
    companion object {
        @JsStatic
        fun list(): Array<JsAiProviderSelectOption> =
            AiProviderSelectOptions.list()
                .map { JsAiProviderSelectOption(label = it.label, value = it.value) }
                .toTypedArray()
    }
}
