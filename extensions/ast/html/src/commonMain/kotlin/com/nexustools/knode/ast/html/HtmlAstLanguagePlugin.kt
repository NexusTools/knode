package com.nexustools.knode.ast.html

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
 * HTML5, XML, and SVG AST language plugin supporting doctypes, void/self-closing tags,
 * rawtext `<script>`/`<style>`, CDATA, entities, processing instructions, and SVG structure.
 */
object HtmlAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "html")

    override val id: String = AstLanguageId.HTML
    override val displayName: String = "HTML / XML / SVG"
    override val fileExtensions: Set<String> = setOf("html", "htm", "xhtml", "xml", "svg", "plist", "xsd", "xsl")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/html", "application/xhtml+xml", "application/xml", "text/xml", "image/svg+xml")
    override val dialectIds: Set<String> = setOf("html5", "xml", "svg")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered HtmlAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        HtmlLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = HtmlLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val parsed = HtmlParser(doc, tokens, options).parseDocument()
        val structural = HtmlStructureExtractor.extract(doc, parsed.program, tokens)
        return AstParseResult(
            languageId = id,
            document = doc,
            program = parsed.program,
            tokens = tokens,
            syntaxTree = parsed.syntaxTree,
            diagnostics = parsed.diagnostics,
            structuralInfo = structural
        )
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult = HtmlIncrementalParser.parseIncremental(previous, edit, options)

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = HtmlIncrementalParser.createSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        HtmlStructureExtractor.extract(result.document, result.program, result.tokens)
}
