package com.nexustools.knode.ast.cpp

import com.nexustools.knode.ast.cpp.compiler.CppCompilerParser
import com.nexustools.knode.ast.cpp.compiler.CppTranslationUnit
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
 * C++23 AST language plugin supporting preprocessor directives, raw strings, modules,
 * concepts/requires, templates, operator overloads, lambdas, attributes, and lossless CSTs.
 */
object CppAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "cpp")

    override val id: String = AstLanguageId.CPP
    override val displayName: String = "C++"
    override val fileExtensions: Set<String> = setOf(
        "cpp", "cc", "cxx", "c++", "hpp", "hh", "hxx", "h++", "ipp", "tpp", "cppm", "ixx"
    )
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/x-c++", "text/x-c++src", "text/x-c++hdr")
    override val dialectIds: Set<String> = setOf("c++11", "c++14", "c++17", "c++20", "c++23")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered CppAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        CppLexer(doc.text, options.maxDiagnostics, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = CppLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = CppLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CppParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    override val semanticExtractor: AstSemanticExtractor = CppSemanticExtractor

    fun parseCompilerAst(
        doc: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): CppTranslationUnit {
        val lexer = CppLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CppCompilerParser(doc, tokens, lexer.diagnosticsList ?: emptyList()).parseTranslationUnit()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = CppIncrementalSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
