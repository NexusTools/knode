package com.nexustools.knode.ast.glsl

import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument

internal enum class GlslDialect {
    GLSL_ES,
    GLSL_460,
    WGSL;

    val isWgsl: Boolean
        get() = this == WGSL

    companion object {
        const val FLAG_GLSL_ES: Int = 1
        const val FLAG_GLSL_460: Int = 2
        const val FLAG_WGSL: Int = 4

        fun resolve(doc: SourceDocument, options: AstParseOptions): GlslDialect {
            val flags = options.dialectFlags
            if ((flags and FLAG_WGSL) != 0) return WGSL
            if ((flags and FLAG_GLSL_ES) != 0) return GLSL_ES
            if ((flags and FLAG_GLSL_460) != 0) return GLSL_460

            val effectivePath = if (options.filePath != "<anonymous>") options.filePath else doc.path
            val lower = effectivePath.trim().lowercase()
            return when {
                lower.endsWith(".wgsl") -> WGSL
                doc.text.contains("@vertex") || doc.text.contains("@fragment") ||
                    doc.text.contains("@compute") || doc.text.contains("fn ") -> WGSL
                doc.text.contains(" es") -> GLSL_ES
                else -> GLSL_460
            }
        }
    }
}
