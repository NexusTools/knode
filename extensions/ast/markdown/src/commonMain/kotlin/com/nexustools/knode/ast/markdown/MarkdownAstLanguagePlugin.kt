package com.nexustools.knode.ast.markdown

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
 * KNode AST language plugin for CommonMark, GFM, and YAML frontmatter Markdown documents.
 */
object MarkdownAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "markdown")

    override val id: String = AstLanguageId.MARKDOWN
    override val displayName: String = "Markdown"
    override val fileExtensions: Set<String> = setOf("md", "markdown", "mdx", "mkd", "mdown")
    override val fileNames: Set<String> = setOf("README", "README.md", "CHANGELOG.md")
    override val mimeTypes: Set<String> = setOf("text/markdown", "text/x-markdown")
    override val dialectIds: Set<String> = setOf("commonmark", "gfm")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered MarkdownAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        MarkdownLexer.tokenize(doc, options)

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = MarkdownLexer.tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        return MarkdownParser(doc, tokens, options).parse()
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult {
        val updatedText = edit.applyTo(previous.document.text)
        val updatedDoc = SourceDocument(previous.document.path, updatedText)
        val tokens = tokenize(updatedDoc, options)
        return MarkdownParser(updatedDoc, tokens, options).parse()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = object : AstIncrementalSession {
        override var currentResult: AstParseResult = parse(doc, options)
            private set

        override fun applyEdit(edit: AstIncrementalEdit): AstParseResult {
            currentResult = parseIncremental(currentResult, edit, options)
            return currentResult
        }

        override fun replaceDocument(text: String): AstParseResult {
            currentResult = parse(SourceDocument(currentResult.document.path, text), options)
            return currentResult
        }
    }

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
