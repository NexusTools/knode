@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.PlainConfigSecretStore
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("PlainConfigSecretStore")
class JsPlainConfigSecretStore : JsAiSecretStore {
    internal val delegate: PlainConfigSecretStore = PlainConfigSecretStore()

    override fun get(account: String): Promise<String?> = Promise.resolve<String?>(null)

    override fun set(account: String, secret: String): Promise<Unit> = Promise.resolve<Unit>(Unit)

    override fun delete(account: String): Promise<Unit> = Promise.resolve<Unit>(Unit)
}
