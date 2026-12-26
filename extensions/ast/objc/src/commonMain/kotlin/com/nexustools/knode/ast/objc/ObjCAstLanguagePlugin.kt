package com.nexustools.knode.ast.objc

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
 * Objective-C and Objective-C++ AST language plugin supporting `@interface`, `@implementation`,
 * `@protocol`, categories, lightweight generics, `@property`, `@selector`, `^` blocks,
 * message sends, `#import`/`@import`, and lossless CSTs.
 */
object ObjCAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "objc")

    override val id: String = AstLanguageId.OBJC
    override val displayName: String = "Objective-C"
    override val fileExtensions: Set<String> = setOf("m", "mm")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf(
        "text/x-objectivec",
        "text/x-objcsrc",
        "text/x-objectivec++"
    )
    override val dialectIds: Set<String> = setOf("objc", "objc++", "arc")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered ObjCAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        ObjCLexer(doc.text, options.maxDiagnostics, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = ObjCLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = ObjCLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return ObjCParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = ObjCIncrementalSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
