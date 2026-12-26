package com.nexustools.knode.ast.json

import com.nexustools.knode.ast.model.AstParseOptions

internal enum class JsonDialect {
    JSON,
    JSONC,
    JSON5;

    val allowsComments: Boolean
        get() = this != JSON

    val allowsJson5: Boolean
        get() = this == JSON5

    companion object {
        const val FLAG_JSON: Int = 1
        const val FLAG_JSONC: Int = 2
        const val FLAG_JSON5: Int = 4

        fun resolve(path: String, options: AstParseOptions): JsonDialect {
            val flags = options.dialectFlags
            if ((flags and FLAG_JSON5) != 0) return JSON5
            if ((flags and FLAG_JSONC) != 0) return JSONC
            if ((flags and FLAG_JSON) != 0) return JSON
            val effectivePath = if (options.filePath != "<anonymous>") options.filePath else path
            val lower = effectivePath.trim().lowercase()
            return when {
                lower.endsWith(".json5") -> JSON5
                lower.endsWith(".jsonc") -> JSONC
                else -> JSON
            }
        }
    }
}
