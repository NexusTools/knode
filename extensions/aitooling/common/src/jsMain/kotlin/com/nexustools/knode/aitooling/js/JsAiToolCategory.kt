@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.tools.AiToolCategory
import kotlin.js.ExperimentalJsExport
import kotlin.js.ExperimentalJsStatic
import kotlin.js.JsExport
import kotlin.js.JsName
import kotlin.js.JsStatic

@JsExport
@JsName("AiToolCategory")
class JsAiToolCategory(val value: String) {
    @JsExport.Ignore
    internal fun toCore(): AiToolCategory = AiToolCategory(value)

    companion object {
        @JsStatic val INSPECT = JsAiToolCategory("inspect")
        @JsStatic val CANVAS = JsAiToolCategory("canvas")
        @JsStatic val LAYER = JsAiToolCategory("layer")
        @JsStatic val VECTOR = JsAiToolCategory("vector")
        @JsStatic val RASTER = JsAiToolCategory("raster")
        @JsStatic val FILTER = JsAiToolCategory("filter")
        @JsStatic val SHARED_OBJECT = JsAiToolCategory("shared_object")
        @JsStatic val LIBRARY = JsAiToolCategory("library")
        @JsStatic val ANIMATION = JsAiToolCategory("animation")
        @JsStatic val FILE = JsAiToolCategory("file")
        @JsStatic val CODE = JsAiToolCategory("code")
        @JsStatic val AGENT = JsAiToolCategory("agent")
        @JsStatic val SYSTEM = JsAiToolCategory("system")
    }
}
