package com.nexustools.knode.ast.css

import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.model.AstTokenCategory
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val cssAstSuite: JestSuiteNode = jestSuite("CssAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers CSS/SCSS/GenericUI plugin and resolves extensions and mime types") {
            AstLanguageRegistry.clear()
            try {
                CssAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.CSS)).toBe(CssAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("styles/theme.scss")).toBe(CssAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("styles/base.css")).toBe(CssAstLanguagePlugin)
                expect(AstLanguageRegistry.findByMimeType("text/css")).toBe(CssAstLanguagePlugin)
                expect(CssAstLanguagePlugin.dialectIds).toContain("genericui-scss")
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("CSS4 / SCSS / GenericUI lexing and stateful tokenizeLineRange") {
        it("tokenizes GenericUI backend directives, variables, custom props, colors, units, and functions") {
            val src = """
                // SCSS line comment
                /* CSS block comment */
                ${'$'}primary: #3b82f6;
                @windows {
                  .btn {
                    --btn-bg: color-mix(in srgb, ${'$'}primary 80%, #fff);
                    width: calc(100% - 16px);
                    color: rgb(255, 255, 255);
                    padding: var(--pad, 0.75rem);
                  }
                }
            """.trimIndent()
            val doc = SourceDocument("theme.scss", src)
            val tokens = CssAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

            expect(kinds).toContain(CssTokenKind.LINE_COMMENT)
            expect(kinds).toContain(CssTokenKind.BLOCK_COMMENT)
            expect(kinds).toContain(CssTokenKind.SCSS_VAR)
            expect(kinds).toContain(CssTokenKind.HASH_COLOR)
            expect(kinds).toContain(CssTokenKind.GENERICUI_AT_KEYWORD)
            expect(kinds).toContain(CssTokenKind.CUSTOM_PROP)
            expect(kinds).toContain(CssTokenKind.FUNCTION_NAME)
            expect(kinds).toContain(CssTokenKind.DIMENSION)

            expect(CssTokenKind.categoryOf(CssTokenKind.HASH_COLOR)).toBe(AstTokenCategory.CSS_COLOR)
            expect(CssTokenKind.categoryOf(CssTokenKind.DIMENSION)).toBe(AstTokenCategory.CSS_UNIT)
        }

        it("maintains multiline block comment state across tokenizeLineRange") {
            val src = """
                /* start
                end */
                @gtk { .a { color: #000; } }
            """.trimIndent()
            val doc = SourceDocument("comment.scss", src)
            val l0 = CssAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(CssLexer.MODE_BLOCK_COMMENT)
            val l1 = CssAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.endState.primaryMode).toBe(CssLexer.MODE_NORMAL)
        }
    }

    describe("GenericUI directives, SCSS modules/mixins/nesting, CST, error recovery, and incremental edits") {
        it("parses all GenericUI platform directives, @backend(...), SCSS @use/@forward/@mixin/@include, and & nesting") {
            val src = """
                @use "tokens/colors" as colors;
                @forward "tokens/spacing" as space-*;

                ${'$'}radius: 8px !default;

                @mixin elevate(${'$'}level: 1) {
                  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.2);
                }

                @windows {
                  .window-frame { border-radius: ${'$'}radius; }
                }
                @macos { .titlebar { height: 28px; } }
                @ios { .safe { padding-top: 44px; } }
                @ipados { .sidebar { width: 320px; } }
                @android { .ripple { --ripple-alpha: 0.12; } }
                @gtk { .headerbar { min-height: 46px; } }
                @kde { .panel { border: 1px solid #333; } }
                @swing { .panel { font-size: 13px; } }
                @curses { .border { color: #ffffff; } }
                @web { .surface { backdrop-filter: blur(8px); } }

                @backend(windows, macos, gtk) {
                  .card {
                    @include elevate(2);
                    --card-pad: 16px;
                    &.active {
                      background: color-mix(in oklch, var(--bg), #000 10%);
                    }
                    & > .title {
                      font-size: calc(1rem + 2px);
                    }
                  }
                }

                @media (min-width: 768px) {
                  .grid { gap: 1rem; }
                }
            """.trimIndent()
            val doc = SourceDocument("app.scss", src)
            val result = CssAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )

            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0).packed).toBe(TextRange.of(0, src.length).packed)

            val nodes = result.program!!.children
            val backends = nodes.filterIsInstance<CssAstNode.BackendDirectiveNode>()
            expect(backends).toHaveLength(11)
            expect(backends.map { it.directiveName }).toEqual(
                listOf("windows", "macos", "ios", "ipados", "android", "gtk", "kde", "swing", "curses", "web", "backend")
            )
            val multiBackend = backends.last()
            expect(multiBackend.targets).toEqual(listOf("windows", "macos", "gtk"))

            val cardRule = multiBackend.body.filterIsInstance<CssAstNode.RuleSetNode>().single()
            expect(cardRule.selectorText).toBe(".card")
            expect(cardRule.declarations.single().isCustomProperty).toBe(true)
            val nestedRules = cardRule.nestedNodes.filterIsInstance<CssAstNode.RuleSetNode>()
            expect(nestedRules).toHaveLength(2)
            expect(nestedRules[0].hasNestingAmpersand).toBe(true)
            expect(nestedRules[0].declarations.single().functionsUsed).toContain("color-mix")
            expect(nestedRules[0].declarations.single().functionsUsed).toContain("var")

            val info = result.structuralInfo
            expect(info.imports.map { it.specifier }).toContain("tokens/colors")
            expect(info.exports.map { it.name }).toContain("elevate")
            expect(info.exports.map { it.name }).toContain("${'$'}radius")
            val backendSym = info.outlineSymbols.single { it.name == "@backend(windows, macos, gtk)" }
            expect(backendSym.kind).toBe(AstOutlineSymbolKind.SECTION)
            expect(backendSym.children.single().name).toBe(".card")
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.REGION }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.FUNCTION }).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("recovers from syntax errors and matches full parse on incremental edits") {
            val bad = """
                .broken {
                  color: ;
                @windows {
                  .ok { width: 10px; }
                }
            """.trimIndent()
            val badRes = CssAstLanguagePlugin.parse(SourceDocument("bad.scss", bad))
            expect(badRes.hasErrors).toBe(true)

            val initial = """
                @windows {
                  .btn {
                    padding: 8px;
                  }
                }
            """.trimIndent()
            val session = CssAstLanguagePlugin.createIncrementalSession(
                SourceDocument("btn.scss", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val idx = initial.indexOf("8px")
            val updated = session.applyEdit(AstIncrementalEdit(idx, idx + 3, "12px"))
            val full = CssAstLanguagePlugin.parse(
                SourceDocument("btn.scss", updated.document.text),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            expect(updated.tokens!!.size).toBe(full.tokens!!.size)
            expect(updated.structuralInfo.outlineSymbols).toEqual(full.structuralInfo.outlineSymbols)
        }
    }
}
