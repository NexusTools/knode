package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Service provider interface for language-aware document and range formatting.
 */
interface CodeFormatter {
    val id: String
    val languageIds: Set<String>
    val priority: Int
        get() = 0

    fun formatDocument(
        uri: String,
        text: String,
        options: CodeFormatOptions = CodeFormatOptions()
    ): List<TextEdit>

    fun formatRange(
        uri: String,
        text: String,
        range: TextRange,
        options: CodeFormatOptions = CodeFormatOptions()
    ): List<TextEdit>
}
