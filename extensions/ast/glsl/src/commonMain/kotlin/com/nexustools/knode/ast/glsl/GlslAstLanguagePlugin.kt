package com.nexustools.knode.ast.glsl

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
 * KNode AST language plugin for GLSL ES 3.20, Vulkan SPIR-V GLSL 4.60, and WGSL shaders.
 */
object GlslAstLanguagePlugin : AstLanguagePlugin {
    private val logger = NullLogger("ast", "glsl")

    override val id: String = AstLanguageId.GLSL
    override val displayName: String = "GLSL / WGSL"
    override val fileExtensions: Set<String> = setOf(
        "glsl", "vert", "frag", "comp", "geom", "tesc", "tese", "wgsl"
    )
    override val fileNames: Set<String> = emptySet()
    override val mimeTypes: Set<String> = setOf(
        "text/x-glsl",
        "application/glsl",
        "text/wgsl",
        "text/x-wgsl"
    )
    override val dialectIds: Set<String> = setOf(
        "glsl-es-320",
        "glsl-460",
        "vulkan-spirv",
        "wgsl"
    )

    fun register() {
        AstLanguageRegistry.register(this)
        logger.debug("Registered GlslAstLanguagePlugin")
    }

    override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer {
        val dialect = GlslDialect.resolve(doc, options)
        return GlslLexer.tokenize(doc, dialect, options)
    }

    override fun tokenizeLineRange(
        doc: SourceDocument,
        startLine: Int,
        endLine: Int,
        initialState: AstLineLexState?
    ): AstLineLexResult = GlslLexer.tokenizeLineRange(doc, startLine, endLine, initialState)

    override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult {
        val dialect = GlslDialect.resolve(doc, options)
        val tokens = GlslLexer.tokenize(doc, dialect, options)
        return GlslParser(doc, tokens, options).parse()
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
