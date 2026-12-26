@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("AiConfigStorage")
interface JsAiConfigStorage {
    fun readText(): Promise<String?>
    fun writeText(content: String): Promise<Unit>
}
