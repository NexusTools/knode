package com.nexustools.knode.codeanalysis.internal

import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.codeanalysis.SemanticAnalyzer

internal object BuiltinSemanticAnalyzers {
    fun createAll(): List<SemanticAnalyzer> =
        AstLanguageId.ALL.map { langId ->
            UniversalAstSemanticAnalyzer(LanguageSemanticProfile.forLanguage(langId))
        }
}
