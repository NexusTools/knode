package com.nexustools.knode.aitooling.tools

import kotlin.jvm.JvmInline

/**
 * Category tag classifying an AI tool for UI grouping and filtering.
 */
@JvmInline
value class AiToolCategory(val value: String) {
    companion object {
        val INSPECT = AiToolCategory("inspect")
        val CANVAS = AiToolCategory("canvas")
        val LAYER = AiToolCategory("layer")
        val VECTOR = AiToolCategory("vector")
        val RASTER = AiToolCategory("raster")
        val FILTER = AiToolCategory("filter")
        val SHARED_OBJECT = AiToolCategory("shared_object")
        val LIBRARY = AiToolCategory("library")
        val ANIMATION = AiToolCategory("animation")
        val FILE = AiToolCategory("file")
        val CODE = AiToolCategory("code")
        val AGENT = AiToolCategory("agent")
        val SYSTEM = AiToolCategory("system")
    }
}
