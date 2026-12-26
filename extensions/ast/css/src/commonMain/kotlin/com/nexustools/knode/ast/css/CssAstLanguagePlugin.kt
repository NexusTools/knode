package com.nexustools.knode.ast.css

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
 * CSS Level 4, SCSS, and GenericUI stylesheet AST language plugin supporting
 * `@windows`..`@web`/`@backend(...)` directives, `@mixin`/`@include`/`@use`/`@forward`,
 * nested `&` selectors, `$variables`, `--custom-props`, and CSS functions.
 */
object CssAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "css")

    override val id: String = AstLanguageId.CSS
    override val displayName: String = "CSS / SCSS / GenericUI"
    override val fileExtensions: Set<String> = setOf("css", "scss", "sass")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/css", "text/x-scss")
    override val dialectIds: Set<String> = setOf("css4", "scss", "genericui-scss")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered CssAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        CssLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = CssLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val parsed = CssParser(doc, tokens, options).parseStylesheet()
        val structural = CssStructureExtractor.extract(doc, parsed.program, tokens)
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
    ): AstParseResult = CssIncrementalParser.parseIncremental(previous, edit, options)

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = CssIncrementalParser.createSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        CssStructureExtractor.extract(result.document, result.program, result.tokens)
}
