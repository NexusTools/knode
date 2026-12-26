package com.nexustools.knode.ast.sql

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
 * SQL AST language plugin supporting ANSI SQL, PostgreSQL, MySQL, and SQLite dialects.
 */
object SqlAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "sql")

    override val id: String = AstLanguageId.SQL
    override val displayName: String = "SQL"
    override val fileExtensions: Set<String> = setOf("sql", "ddl", "dml", "psql", "sqlite")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("application/sql", "text/x-sql")
    override val dialectIds: Set<String> = setOf("ansi", "postgresql", "mysql", "sqlite")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered SqlAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        SqlLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = SqlLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val parsed = SqlParser(doc, tokens, options).parseScript()
        val structural = SqlStructureExtractor.extract(doc, parsed.program, tokens)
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
    ): AstParseResult = SqlIncrementalParser.parseIncremental(previous, edit, options)

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = SqlIncrementalParser.createSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        SqlStructureExtractor.extract(result.document, result.program, result.tokens)
}
