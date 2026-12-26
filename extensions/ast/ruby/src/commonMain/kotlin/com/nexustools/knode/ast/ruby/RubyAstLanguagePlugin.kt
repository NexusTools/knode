package com.nexustools.knode.ast.ruby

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
 * Ruby 3.4 AST language plugin supporting modules, classes, singleton classes, heredocs,
 * regex vs division disambiguation, string interpolation, percent arrays, and `=begin..=end`.
 */
object RubyAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "ruby")

    override val id: String = AstLanguageId.RUBY
    override val displayName: String = "Ruby"
    override val fileExtensions: Set<String> = setOf("rb", "rake", "gemspec", "ru", "rbw")
    override val fileNames: Set<String> = setOf("Rakefile", "Gemfile", "Guardfile", "Vagrantfile", "Podfile", "Fastfile")
    override val mimeTypes: Set<String> = setOf("text/x-ruby", "application/x-ruby")
    override val dialectIds: Set<String> = setOf("ruby3.4", "ruby3", "ruby")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered RubyAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        RubyLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = RubyLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val parsed = RubyParser(doc, tokens, options).parseProgram()
        val structural = RubyStructureExtractor.extract(doc, parsed.program, tokens)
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
    ): AstParseResult = RubyIncrementalParser.parseIncremental(previous, edit, options)

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = RubyIncrementalParser.createSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        RubyStructureExtractor.extract(result.document, result.program, result.tokens)
}
