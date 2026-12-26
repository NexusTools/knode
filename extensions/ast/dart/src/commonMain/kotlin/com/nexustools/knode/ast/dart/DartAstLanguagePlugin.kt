package com.nexustools.knode.ast.dart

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
 * Dart 3.7 AST language plugin supporting sound null-safety, sealed hierarchies,
 * mixins, extensions, extension types, generators, cascades, and string interpolation.
 */
object DartAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "dart")

    override val id: String = AstLanguageId.DART
    override val displayName: String = "Dart"
    override val fileExtensions: Set<String> = setOf("dart")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/x-dart", "application/dart")
    override val dialectIds: Set<String> = setOf("dart3.7", "dart3", "dart")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered DartAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        DartLexer(doc.text, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = DartLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        val parsed = DartParser(doc, tokens, options).parseCompilationUnit()
        val structural = DartStructureExtractor.extract(doc, parsed.program, tokens)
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
    ): AstParseResult = DartIncrementalParser.parseIncremental(previous, edit, options)

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = DartIncrementalParser.createSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        DartStructureExtractor.extract(result.document, result.program, result.tokens)
}
