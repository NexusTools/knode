package com.nexustools.knode.ast.kotlin

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalEdit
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
 * First-party Kotlin 2.5 / `.kts` / GenericUI DSL AST plugin and Layer 0 tokenizer.
 */
object KotlinAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "kotlin")

    override val id: String = AstLanguageId.KOTLIN
    override val displayName: String = "Kotlin"
    override val fileExtensions: Set<String> = setOf("kt", "kts")
    override val fileNames: Set<String> = setOf("build.gradle.kts", "settings.gradle.kts")
    override val mimeTypes: Set<String> = setOf("text/x-kotlin", "text/kotlin")
    override val dialectIds: Set<String> = setOf("kotlin2.5", "kts", "kmp", "compose", "genericui")

    val supportsIncremental: Boolean = true

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered KotlinAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        KotlinLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult {
        if (doc.lineCount == 0) {
            return AstLineLexResult(TokenBuffer(0), AstLineLexState(0, 0L, 0))
        }
        val sLine = startLine.coerceIn(0, doc.lineCount - 1)
        val eLine = endLine.coerceIn(sLine, doc.lineCount - 1)
        val startOffset = doc.lineRange(sLine).start
        val endOffset = doc.lineRange(eLine).end
        val (tokens, state) = KotlinLexer(doc.text).tokenizeRange(startOffset, endOffset, eLine, initialState)
        return AstLineLexResult(tokens, state)
    }

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = KotlinLexer(doc.text, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return KotlinParser(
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

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        newSource: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult = KotlinIncrementalSupport.parseIncremental(previous, edit, newSource, options, ::parse)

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
