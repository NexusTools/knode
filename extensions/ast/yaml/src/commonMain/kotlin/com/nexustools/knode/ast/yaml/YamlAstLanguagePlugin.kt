package com.nexustools.knode.ast.yaml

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
 * KNode AST language plugin for YAML 1.2 documents and streams.
 */
object YamlAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "yaml")

    override val id: String = AstLanguageId.YAML
    override val displayName: String = "YAML"
    override val fileExtensions: Set<String> = setOf("yaml", "yml")
    override val fileNames: Set<String> = setOf(".yamllint")
    override val mimeTypes: Set<String> = setOf(
        "application/yaml",
        "application/x-yaml",
        "text/yaml",
        "text/x-yaml"
    )
    override val dialectIds: Set<String> = setOf("yaml-1.2", "yaml")

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered YamlAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
        YamlLexer.tokenize(doc, options)

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = YamlLexer.tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val tokens = tokenize(doc, options)
        return YamlParser(doc, tokens, options).parse()
    }

    fun parseIncremental(
        previous: AstParseResult,
        edit: AstIncrementalEdit,
        options: AstParseOptions = AstParseOptions()
    ): AstParseResult {
        val updatedText = edit.applyTo(previous.document.text)
        val updatedDoc = SourceDocument(previous.document.path, updatedText)
        val tokens = tokenize(updatedDoc, options)
        return YamlParser(updatedDoc, tokens, options).parse()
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
