package com.nexustools.knode.ast.java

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
 * First-party Java 25 AST plugin and Layer 0 tokenizer.
 */
object JavaAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "java")

    override val id: String = AstLanguageId.JAVA
    override val displayName: String = "Java"
    override val fileExtensions: Set<String> = setOf("java")
    override val fileNames: Set<String> = setOf("module-info.java", "package-info.java")
    override val mimeTypes: Set<String> = setOf("text/x-java-source", "text/x-java")
    override val dialectIds: Set<String> = setOf("java25", "java21", "java17")

    val supportsIncremental: Boolean = true

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered JavaAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        JavaLexer(doc.text, options.budgetCheck).tokenizeAll()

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
        val (tokens, state) = JavaLexer(doc.text).tokenizeRange(startOffset, endOffset, eLine, initialState)
        return AstLineLexResult(tokens, state)
    }

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        return JavaParser(doc, tokens, options).parseRange()
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        newSource: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult = JavaIncrementalSupport.parseIncremental(previous, edit, newSource, options, ::parse)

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
