@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.FsAiConfigStorage
import com.nexustools.knode.aitooling.js.internal.JsAiBridge.jsPromise
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.Promise

@JsExport
@JsName("FsAiConfigStorage")
class JsFsAiConfigStorage(configDir: String) : JsAiConfigStorage {
    internal val delegate: FsAiConfigStorage = FsAiConfigStorage(configDir)

    val configPath: String
        get() = delegate.configPath

    override fun readText(): Promise<String?> = jsPromise { delegate.readText() }

    override fun writeText(content: String): Promise<Unit> = jsPromise { delegate.writeText(content) }
}
