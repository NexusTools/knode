@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.config.AiToolingSettingsSchema
import com.nexustools.knode.schema.js.JsObjectSchema
import com.nexustools.knode.schema.js.JsSchemaDescriptor
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("AiConfigFunctions")
class JsAiConfigFunctions private constructor() {
    companion object {
        @JsStatic
        fun getDefaultOSConfigDir(appName: String = "AICore"): String =
            com.nexustools.knode.aitooling.config.getDefaultOSConfigDir(appName = appName)

        @JsStatic
        fun getAiToolingSettingsSchema(): JsSchemaDescriptor {
            AiToolingSettingsSchema.registerBuiltins()
            return JsSchemaDescriptor.wrap(AiToolingSettingsSchema)
        }

        @JsStatic
        fun getAiToolingSettingsObjectSchema(): JsObjectSchema {
            AiToolingSettingsSchema.registerBuiltins()
            return JsObjectSchema.wrap(AiToolingSettingsSchema.objectSchema)
        }
    }
}
