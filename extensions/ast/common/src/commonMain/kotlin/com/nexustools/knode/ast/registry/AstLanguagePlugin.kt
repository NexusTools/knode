package com.nexustools.knode.ast.registry

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.source.SourceDocument

/**
 * Language plugin contract implemented by each `:extensions:ast:<lang>` module.
 */
interface AstLanguagePlugin {
    val id: String
    val displayName: String
    val fileExtensions: Set<String>
    val fileNames: Set<String>
    val mimeTypes: Set<String>
    val dialectIds: Set<String>

    fun tokenize(
        doc: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): TokenBuffer

    fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState? = null
    ): AstLineLexResult

    fun parse(
        doc: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult

    fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstIncrementalSession

    fun extractStructure(result: AstParseResult): AstStructuralInfo

    val semanticExtractor: AstSemanticExtractor?
        get() = null
}
