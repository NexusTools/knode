package com.nexustools.knode.ast.c

import com.nexustools.knode.ast.c.compiler.CCompilerParser
import com.nexustools.knode.ast.c.compiler.CTranslationUnit
import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.registry.AstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * C23 AST language plugin providing Layer 0 lexing with preprocessor directives and digraphs,
 * recursive-descent parsing, optional lossless CSTs, and structural extraction.
 */
object CAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "c")

    override val id: String = AstLanguageId.C
    override val displayName: String = "C"
    override val fileExtensions: Set<String> = setOf("c", "h", "i")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/x-c", "text/x-csrc", "text/x-chdr")
    override val dialectIds: Set<String> = setOf("c89", "c99", "c11", "c17", "c23")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered CAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        CLexer(doc.text, options.maxDiagnostics, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = CLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = CLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    override val semanticExtractor: AstSemanticExtractor = CSemanticExtractor

    fun parseCompilerAst(
        doc: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): CTranslationUnit {
        val lexer = CLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CCompilerParser(doc, tokens, lexer.diagnosticsList ?: emptyList()).parseTranslationUnit()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = CIncrementalSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
