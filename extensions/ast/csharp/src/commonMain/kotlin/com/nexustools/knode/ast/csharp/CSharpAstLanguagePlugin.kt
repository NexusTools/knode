package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.csharp.compiler.CsCompilationUnit
import com.nexustools.knode.ast.csharp.compiler.CsCompilerParser
import com.nexustools.knode.ast.lex.TokenBuffer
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
 * C# 13 AST language plugin supporting interpolated/raw strings (`$$"""..."""`),
 * file-scoped and block namespaces, records, primary constructors, properties (`get`/`init`/`set`),
 * pattern matching, LINQ, `#region`/`#if` preprocessor directives, and lossless CSTs.
 */
object CSharpAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "csharp")

    override val id: String = AstLanguageId.CSHARP
    override val displayName: String = "C#"
    override val fileExtensions: Set<String> = setOf("cs", "csx", "cake")
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf("text/x-csharp", "text/csharp")
    override val dialectIds: Set<String> = setOf("csharp10", "csharp11", "csharp12", "csharp13")
    override val semanticExtractor: AstSemanticExtractor = CSharpSemanticExtractor

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered CSharpAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        CSharpLexer(doc.text, options.maxDiagnostics, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = CSharpLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = CSharpLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CSharpParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    fun parseCompilerAst(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): CsCompilationUnit {
        val lexer = CSharpLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return CsCompilerParser(
            doc = doc,
            tokens = tokens,
            lexerDiagnostics = lexer.diagnosticsList ?: emptyList(),
            maxDiagnostics = options.maxDiagnostics
        ).parseCompilationUnit()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = CSharpIncrementalSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
