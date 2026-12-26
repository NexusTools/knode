package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstLineLexState
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.python.compiler.PyCompilerParser
import com.nexustools.knode.ast.python.compiler.PyProgram
import com.nexustools.knode.ast.registry.AstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.nulllogger.NullLogger

/**
 * Python 3.13 AST language plugin providing Layer 0 indentation-aware lexing,
 * f-string tokenization, recursive-descent parsing, optional lossless CSTs, and structural extraction.
 */
object PythonAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "python")

    override val id: String = AstLanguageId.PYTHON
    override val displayName: String = "Python"
    override val fileExtensions: Set<String> = setOf("py", "pyi", "pyw", "pyx", "pxd")
    override val fileNames: Set<String> = setOf("SConstruct", "SConscript", "BUCK")
    override val mimeTypes: Set<String> = setOf(
        "text/x-python",
        "application/x-python-code",
        "text/x-script.python"
    )
    override val dialectIds: Set<String> = setOf("python3", "python3.13", "pyi", "cython")
    override val semanticExtractor: AstSemanticExtractor = PythonSemanticExtractor

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered PythonAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        PythonLexer(doc.text, options.maxDiagnostics, options.budgetCheck).tokenizeAll()

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = PythonLexer(doc.text).tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val lexer = PythonLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return PythonParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    fun parseCompilerAst(doc: SourceDocument, options: AstParseOptions = AstParseOptions()): PyProgram {
        val lexer = PythonLexer(doc.text, options.maxDiagnostics, options.budgetCheck)
        val tokens = lexer.tokenizeAll()
        return PyCompilerParser(doc, tokens, options, lexer.diagnosticsList ?: emptyList()).parseProgram()
    }

    override fun createIncrementalSession(
        doc: SourceDocument,
        options: AstParseOptions
    ): AstIncrementalSession = PythonIncrementalSession(doc, options)

    override fun extractStructure(result: AstParseResult): AstStructuralInfo =
        result.structuralInfo
}
