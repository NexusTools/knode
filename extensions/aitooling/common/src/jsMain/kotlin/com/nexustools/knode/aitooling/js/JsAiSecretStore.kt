@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("AiSecretStore")
interface JsAiSecretStore {
    fun get(account: String): Promise<String?>
    fun set(account: String, secret: String): Promise<Unit>
    fun delete(account: String): Promise<Unit>
}
