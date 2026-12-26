package com.nexustools.knode.codeanalysis

/**
 * Formatting options controlling indentation, whitespace trimming, and trailing newline behavior.
 */
data class CodeFormatOptions(
    val tabSize: Int = 4,
    val insertSpaces: Boolean = true,
    val trimTrailingWhitespace: Boolean = true,
    val insertFinalNewline: Boolean = true
)
