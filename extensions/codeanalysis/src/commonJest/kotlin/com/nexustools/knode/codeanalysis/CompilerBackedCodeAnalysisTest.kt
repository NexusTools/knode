package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.lex.TokenBuffer
import com.nexustools.knode.ast.model.AstDiagnostic
import com.nexustools.knode.ast.model.AstDiagnosticSeverity
import com.nexustools.knode.ast.model.AstIncrementalSession
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstParseResult
import com.nexustools.knode.ast.model.AstStructuralInfo
import com.nexustools.knode.ast.registry.AstLanguagePlugin
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.registry.AstLineLexResult
import com.nexustools.knode.ast.registry.AstSemanticExtractor
import com.nexustools.knode.ast.registry.AstSemanticReference
import com.nexustools.knode.ast.registry.AstSemanticSnapshot
import com.nexustools.knode.ast.registry.AstSemanticSymbol
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.codeanalysis.internal.LanguageSemanticProfile
import com.nexustools.knode.codeanalysis.internal.UniversalAstSemanticAnalyzer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val compilerBackedCodeAnalysisSuite: JestSuiteNode = jestSuite("CompilerBackedCodeAnalysis") {
    it("uses AstSemanticExtractor snapshot when provided by AstLanguagePlugin") {
        val langId = "compiler-test-lang"
        val docText = "class Widget { fun render(x: Int): String }"
        val widgetRange = TextRange.of(0, docText.length)
        val widgetSel = TextRange.of(6, 12)
        val renderRange = TextRange.of(15, 41)
        val renderSel = TextRange.of(19, 25)
        val refRange = TextRange.of(19, 25)

        val extractor = object : AstSemanticExtractor {
            override fun extract(doc: SourceDocument, options: AstParseOptions): AstSemanticSnapshot =
                AstSemanticSnapshot(
                    symbols = listOf(
                        AstSemanticSymbol(
                            name = "Widget",
                            qualifiedName = "demo.Widget",
                            kind = "class",
                            range = widgetRange,
                            selectionRange = widgetSel,
                            superTypes = listOf("BaseWidget")
                        ),
                        AstSemanticSymbol(
                            name = "render",
                            qualifiedName = "demo.Widget.render",
                            kind = "method",
                            range = renderRange,
                            selectionRange = renderSel,
                            containerQualifiedName = "demo.Widget",
                            returnType = "String",
                            parameterNames = listOf("x"),
                            parameterTypes = listOf("Int")
                        )
                    ),
                    references = listOf(
                        AstSemanticReference(
                            name = "render",
                            qualifier = "Widget",
                            kind = "member_call",
                            range = refRange,
                            argumentCount = 1
                        )
                    ),
                    diagnostics = listOf(
                        AstDiagnostic(
                            range = renderSel,
                            severity = AstDiagnosticSeverity.WARNING,
                            code = "TEST_WARNING",
                            message = "Compiler warning from snapshot"
                        )
                    )
                )
        }

        val plugin = object : AstLanguagePlugin {
            override val id: String = langId
            override val displayName: String = "Compiler Test Lang"
            override val fileExtensions: Set<String> = setOf("ctl")
            override val fileNames: Set<String> = emptySet()
            override val mimeTypes: Set<String> = emptySet()
            override val dialectIds: Set<String> = emptySet()
            override val semanticExtractor: AstSemanticExtractor = extractor

            override fun tokenize(doc: SourceDocument, options: AstParseOptions): TokenBuffer =
                TokenBuffer()

            override fun tokenizeLineRange(
                doc: SourceDocument,
                startLine: Int,
                endLine: Int,
                initialState: com.nexustools.knode.ast.model.AstLineLexState?
            ): AstLineLexResult = AstLineLexResult(
                tokens = TokenBuffer(),
                endState = initialState ?: com.nexustools.knode.ast.model.AstLineLexState(
                    lineIndex = endLine,
                    modeStackHash = 0L,
                    primaryMode = 0
                )
            )

            override fun parse(doc: SourceDocument, options: AstParseOptions): AstParseResult =
                AstParseResult(
                    languageId = langId,
                    document = doc,
                    program = null,
                    tokens = TokenBuffer(),
                    syntaxTree = null,
                    diagnostics = emptyList(),
                    structuralInfo = AstStructuralInfo()
                )

            override fun createIncrementalSession(doc: SourceDocument, options: AstParseOptions): AstIncrementalSession {
                throw UnsupportedOperationException("Not needed for test")
            }

            override fun extractStructure(result: AstParseResult): AstStructuralInfo = AstStructuralInfo()
        }

        AstLanguageRegistry.register(plugin)
        val workspace = AnalysisWorkspace()
        val doc = SourceDocument("/demo/Widget.ctl", docText)
        val parseResult = plugin.parse(doc)
        val analyzer = UniversalAstSemanticAnalyzer(LanguageSemanticProfile.forLanguage(langId))
        val model = analyzer.analyze(
            SemanticAnalysisContext(
                uri = doc.path,
                languageId = langId,
                contentHash = workspace.sha256Hex(docText),
                document = doc,
                parseResult = parseResult,
                workspace = workspace
            )
        )

        expect(model.symbols.size).toBe(2)
        val widget = model.symbols.first { it.name == "Widget" }
        val render = model.symbols.first { it.name == "render" }
        expect(widget.superTypes.contains("BaseWidget")).toBe(true)
        expect(render.containerId).toBe(widget.id)
        expect(render.returnType).toBe("String")
        expect(render.parameters.size).toBe(1)
        expect(render.parameters.first().name).toBe("x")
        expect(render.parameters.first().typeText).toBe("Int")
        expect(model.typeEdges.size).toBe(1)
        expect(model.references.any { it.kind == ReferenceKind.MEMBER_CALL }).toBe(true)
        expect(model.astDiagnostics.size).toBe(1)
        expect(model.astDiagnostics.first().message).toBe("Compiler warning from snapshot")
    }
}
