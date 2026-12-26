package com.nexustools.knode.ast.shell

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
 * KNode AST language plugin for POSIX sh, Bash, Zsh, and PowerShell scripts.
 */
object ShellAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "shell")

    override val id: String = AstLanguageId.SHELL
    override val displayName: String = "Shell"
    override val fileExtensions: Set<String> = setOf("sh", "bash", "zsh", "ksh", "fish", "ps1", "psm1", "psd1")
    override val fileNames: Set<String> = setOf(".bashrc", ".bash_profile", ".zshrc", ".zprofile", ".profile", "PKGBUILD")
    override val mimeTypes: Set<String> = setOf(
        "application/x-sh",
        "text/x-shellscript",
        "application/x-powershell",
        "text/x-powershell"
    )
    override val dialectIds: Set<String> = setOf("posix", "bash", "zsh", "powershell")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered ShellAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer {
        val dialect = ShellDialect.resolve(doc, options)
        return ShellLexer.tokenize(doc, dialect, options)
    }

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = ShellLexer.tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val dialect = ShellDialect.resolve(doc, options)
        val tokens = ShellLexer.tokenize(doc, dialect, options)
        return ShellParser(doc, tokens, dialect, options).parse()
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult {
        val updatedText = edit.applyTo(previous.document.text)
        val updatedDoc = SourceDocument(previous.document.path, updatedText)
        return parse(updatedDoc, options)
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
