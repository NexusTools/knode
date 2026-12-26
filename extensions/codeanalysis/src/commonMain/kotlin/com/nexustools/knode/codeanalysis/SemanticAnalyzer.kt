package com.nexustools.knode.codeanalysis

/**
 * Hot-loadable semantic analyzer SPI implemented by built-in and `.jdp` plugin analyzers.
 */
interface SemanticAnalyzer {
    val id: String
    val languageIds: Set<String>
    val priority: Int
        get() = 0

    fun supports(languageId: String): Boolean =
        languageId.trim().lowercase() in languageIds

    fun analyze(context: SemanticAnalysisContext): FileSemanticModel
}
