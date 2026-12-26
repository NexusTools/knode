package com.nexustools.knode.ast.php

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.php.compiler.PhpCompilerParser
import com.nexustools.knode.ast.php.compiler.PhpProgram
import com.nexustools.knode.ast.registry.AstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * First-party PHP 7.4-8.5 and `kphp` AST plugin with 9-state Layer 0 lexer.
 */
object PhpAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "php")

    override val id: String = AstLanguageId.PHP
    override val displayName: String = "PHP"
    override val fileExtensions: Set<String> = setOf("php", "phtml", "php8", "inc")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf(
        "application/x-httpd-php",
        "text/x-php",
        "application/php"
    )
    override val dialectIds: Set<String> = setOf("php74", "php80", "php81", "php82", "php83", "php84", "php85", "kphp")

    val supportsIncremental: Boolean = true

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered PhpAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        PhpLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult {
        if (doc.lineCount == 0) {
            return AstLineLexResult(TokenBuffer(0), AstLineLexState(0, 0L, PhpTokenKind.STATE_HTML))
        }
        val sLine = startLine.coerceIn(0, doc.lineCount - 1)
        val eLine = endLine.coerceIn(sLine, doc.lineCount - 1)
        val startOffset = doc.lineRange(sLine).start
        val endOffset = doc.lineRange(eLine).end
        val (tokens, state) = PhpLexer(doc.text).tokenizeRange(startOffset, endOffset, eLine, initialState)
        return AstLineLexResult(tokens, state)
    }

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = PhpLexer(doc.text, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return PhpParser(
            doc = doc,
            tokens = tokens,
            options = options,
            tokenKinds = lexer.rawKinds,
            tokenStarts = lexer.rawStarts,
            tokenEnds = lexer.rawEnds,
            tokenFlags = lexer.rawFlags,
            totalTokens = lexer.tokenCount,
            hasComments = lexer.hasComments,
            errorIndices = lexer.errorIndices,
            errorCount = lexer.errorCount,
            commentFoldIndices = lexer.commentFoldIndices,
            commentFoldCount = lexer.commentFoldCount
        ).parseRange()
    }

    fun parseCompilerAst(
        doc: SourceDocument,
        shortOpenTag: Boolean = true,
        options: AstParseOptions = AstParseOptions(errorRecovery = false)
    ): PhpProgram = PhpCompilerParser.parse(doc, shortOpenTag = shortOpenTag, options = options)

    fun parseCompilerAst(
        source: String,
        path: String = "<eval>",
        shortOpenTag: Boolean = true,
        options: AstParseOptions = AstParseOptions(errorRecovery = false)
    ): PhpProgram = parseCompilerAst(SourceDocument(path, source), shortOpenTag = shortOpenTag, options = options)

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        newSource: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult = PhpIncrementalSupport.parseIncremental(previous, edit, newSource, options, ::parse)

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = object : AstIncrementalSession {
        override var currentResult: AstParseResult = parse(doc, options)
            private set

        override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
            val updatedText = edit.applyTo(currentResult.document.text)
            val newDoc = SourceDocument(currentResult.document.path, updatedText)
            currentResult = parseIncremental(currentResult, edit, newDoc, options)
            return currentResult
        }

        override fun replaceDocument(text: String): AstParseResult {
            currentResult = parse(SourceDocument(currentResult.document.path, text), options)
            return currentResult
        }
    }

    override fun extractStructure(result: AstParseResult): AstStructuralInfo = result.structuralInfo

    fun extractStructure(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): AstStructuralInfo =
        parse(doc, options).structuralInfo
}
