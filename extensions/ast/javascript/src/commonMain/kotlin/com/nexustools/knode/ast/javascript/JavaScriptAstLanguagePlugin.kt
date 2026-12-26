package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.javascript.compiler.JsCompilerParser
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
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * First-party ES2024+ / JSX / CommonJS / ESM AST plugin and Layer 0 tokenizer.
 */
object JavaScriptAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "javascript")

    override val id: String = AstLanguageId.JAVASCRIPT
    override val displayName: String = "JavaScript"
    override val fileExtensions: Set<String> = setOf("js", "mjs", "cjs", "jsx")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf(
        "application/javascript",
        "text/javascript",
        "application/ecmascript",
        "text/jsx"
    )
    override val dialectIds: Set<String> = setOf("es2024", "esm", "commonjs", "jsx")

    val supportsIncremental: Boolean = true

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered JavaScriptAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer {
        val isTs = (options.dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
        return JavaScriptLexer(doc.text, isTypeScript = isTs, budgetCheck = options.budgetCheck).tokenizeAll()
    }

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = tokenizeLineRange(doc, startLine, endLine, initialState, dialectFlags = 0)

    fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?,
        dialectFlags: Int
    ): AstLineLexResult {
        if (doc.lineCount == 0) {
            return AstLineLexResult(TokenBuffer(0), AstLineLexState(0, 0L, 0))
        }
        val sLine = startLine.coerceIn(0, doc.lineCount - 1)
        val eLine = endLine.coerceIn(sLine, doc.lineCount - 1)
        val startOffset = doc.lineRange(sLine).start
        val endOffset = doc.lineRange(eLine).end
        val isTs = (dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
        val (tokens, state) = JavaScriptLexer(doc.text, isTypeScript = isTs)
            .tokenizeRange(startOffset, endOffset, eLine, initialState)
        return AstLineLexResult(tokens, state)
    }

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val isTs = (options.dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
        val lexer = JavaScriptLexer(doc.text, isTypeScript = isTs, budgetCheck = options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return JavaScriptParser(
            doc = doc,
            tokens = tokens,
            options = options,
            languageId = id,
            hasComments = lexer.hasComments,
            errorIndices = lexer.errorIndices,
            errorCount = lexer.errorCount,
            commentFoldIndices = lexer.commentFoldIndices,
            commentFoldCount = lexer.commentFoldCount
        ).parseRange()
    }

    fun <R> tokenizeRaw(
        doc: SourceDocument,
        options: AstParseOptions,
        consumer: (
            tokens: TokenBuffer,
            hasComments: Boolean,
            errorIndices: IntArray?,
            errorCount: Int,
            commentFoldIndices: IntArray?,
            commentFoldCount: Int
        ) -> R
    ): R {
        val isTs = (options.dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
        val lexer = JavaScriptLexer(doc.text, isTypeScript = isTs, budgetCheck = options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return consumer(
            tokens,
            lexer.hasComments,
            lexer.errorIndices,
            lexer.errorCount,
            lexer.commentFoldIndices,
            lexer.commentFoldCount
        )
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        newSource: SourceDocument,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult = JavaScriptIncrementalSupport.parseIncremental(previous, edit, newSource, options, ::parse)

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

    fun parseCompilerAst(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): JsProgram {
        val isTs = (options.dialectFlags and JavaScriptTokenKind.DIALECT_TYPESCRIPT) != 0
        val tokens = JavaScriptLexer(doc.text, isTypeScript = isTs, budgetCheck = options.budgetCheck).tokenizeAll()
        return parseCompilerAstFromTokens(doc, tokens, options)
    }

    fun parseCompilerAst(source: String, path: String = "<eval>", options: AstParseOptions = AstParseOptions()): JsProgram =
        parseCompilerAst(SourceDocument(path, source), options)

    fun parseCompilerAstFromTokens(
        doc: SourceDocument,
        tokens: TokenBuffer,
        options: AstParseOptions = AstParseOptions()
    ): JsProgram = JsCompilerParser(doc, tokens, options).parseProgram()
}
