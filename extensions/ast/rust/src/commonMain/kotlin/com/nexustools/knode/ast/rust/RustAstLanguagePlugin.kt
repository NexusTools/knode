package com.nexustools.knode.ast.rust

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
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * Rust 2024 AST language plugin supporting nested block comments, lifetime vs character
 * disambiguation, raw/byte/C strings, attributes, `macro_rules!` and macro invocations,
 * visibility modifiers, traits/impls/structs/enums/fn, and lossless CSTs.
 */
object RustAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "rust")

    override val id: String = AstLanguageId.RUST
    override val displayName: String = "Rust"
    override val fileExtensions: Set<String> = setOf("rs")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/rust", "text/x-rust")
    override val dialectIds: Set<String> = setOf("rust2018", "rust2021", "rust2024")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered RustAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        RustLexer(doc.text, options.maxDiagnostics, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = RustLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = RustLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return RustParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = RustIncrementalSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
