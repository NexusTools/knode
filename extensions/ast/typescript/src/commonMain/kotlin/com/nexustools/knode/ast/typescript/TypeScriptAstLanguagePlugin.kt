package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptAstLanguagePlugin
import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
import com.nexustools.knode.ast.javascript.compiler.JsProgram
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
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * First-party TypeScript / TSX / `.d.ts` AST plugin extending [JavaScriptAstLanguagePlugin]'s Layer 0 lexer.
 */
object TypeScriptAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "typescript")

    override val id: String = AstLanguageId.TYPESCRIPT
    override val displayName: String = "TypeScript"
    override val fileExtensions: Set<String> = setOf("ts", "tsx", "mts", "cts")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf(
        "application/typescript",
        "text/typescript",
        "text/tsx"
    )
    override val dialectIds: Set<String> = setOf("ts", "tsx", "dts")

    val supportsIncremental: Boolean = true

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered TypeScriptAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        JavaScriptAstLanguagePlugin.tokenize(
            doc,
            options.copy(dialectFlags = options.dialectFlags or JavaScriptTokenKind.DIALECT_TYPESCRIPT)
        )

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = JavaScriptAstLanguagePlugin.tokenizeLineRange(
        doc,
        startLine,
        endLine,
        initialState,
        dialectFlags = JavaScriptTokenKind.DIALECT_TYPESCRIPT
    )

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tsOptions = options.copy(dialectFlags = options.dialectFlags or JavaScriptTokenKind.DIALECT_TYPESCRIPT)
        return JavaScriptAstLanguagePlugin.tokenizeRaw(doc, tsOptions) {
                tokens, hasComments, errIdx, errCount, foldIdx, foldCount ->
            TypeScriptParser(
                doc = doc,
                tokens = tokens,
                options = tsOptions,
                hasComments = hasComments,
                errorIndices = errIdx,
                errorCount = errCount,
                commentFoldIndices = foldIdx,
                commentFoldCount = foldCount
            ).parseRange()
        }
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        newSource: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult = TypeScriptIncrementalSupport.parseIncremental(previous, edit, newSource, options, ::parse)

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

    override val semanticExtractor: AstSemanticExtractor = TypeScriptSemanticExtractor

    override fun extractStructure(result: AstParseResult): AstStructuralInfo = result.structuralInfo

    fun extractStructure(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): AstStructuralInfo =
        parse(doc, options).structuralInfo

    fun parseCompilerAst(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): JsProgram {
        val tsOptions = options.copy(dialectFlags = options.dialectFlags or JavaScriptTokenKind.DIALECT_TYPESCRIPT)
        return JavaScriptAstLanguagePlugin.parseCompilerAst(doc, tsOptions)
    }

    fun parseCompilerAst(source: String, path: String = "<eval>", options: AstParseOptions = AstParseOptions()): JsProgram =
        parseCompilerAst(SourceDocument(path, source), options)

    fun parseCompilerAstFromTokens(
        doc: SourceDocument,
        tokens: TokenBuffer,
        options: AstParseOptions = AstParseOptions()
    ): JsProgram {
        val tsOptions = options.copy(dialectFlags = options.dialectFlags or JavaScriptTokenKind.DIALECT_TYPESCRIPT)
        return JavaScriptAstLanguagePlugin.parseCompilerAstFromTokens(doc, tokens, tsOptions)
    }
}
