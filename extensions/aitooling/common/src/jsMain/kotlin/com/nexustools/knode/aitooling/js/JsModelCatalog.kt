@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.emptyJsObject
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import com.nexustools.knode.aitooling.js.internal.toJs
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic
import kotlin.js.Promise

@JsExport
@JsName("ModelCatalog")
class JsModelCatalog private constructor() {
    companion object {
        @JsStatic
        val defaultModelDatabase: dynamic
            get() {
                val obj = emptyJsObject()
                for ((provider, models) in com.nexustools.knode.aitooling.catalog.defaultModelDatabase) {
                    obj[provider] = models.map { it.toJs() }.toTypedArray()
                }
                return obj
            }

        @JsStatic
        fun getFallbackModels(provider: String): Array<JsModelInfo> =
            ModelCatalog.getFallbackModels(provider).map { it.toJs() }.toTypedArray()

        @JsStatic
        fun fetchAvailableModels(
            provider: String,
            apiKey: String? = null,
            baseUrl: String? = null
        ): Promise<Array<JsModelInfo>> = jsPromise {
            ModelCatalog.fetchAvailableModels(provider, apiKey, baseUrl).map { it.toJs() }.toTypedArray()
        }
    }
}
