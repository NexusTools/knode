package com.nexustools.knode.ast.html

import com.nexustools.knode.ast.model.AstFoldingKind
import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val htmlAstSuite: JestSuiteNode = jestSuite("HtmlAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers HTML/XML/SVG plugin and resolves extensions and mime types") {
            AstLanguageRegistry.clear()
            try {
                HtmlAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.HTML)).toBe(HtmlAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("index.html")).toBe(HtmlAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("assets/logo.svg")).toBe(HtmlAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("config/manifest.xml")).toBe(HtmlAstLanguagePlugin)
                expect(AstLanguageRegistry.findByMimeType("image/svg+xml")).toBe(HtmlAstLanguagePlugin)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("HTML5, XML, and SVG lexing and stateful tokenizeLineRange") {
        it("tokenizes doctypes, PI, CDATA, entities, quoted/unquoted attributes, and rawtext script/style") {
            val src = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE html>
                <html lang=en data-mode='dark'>
                  <head>
                    <style>body { color: #fff; }</style>
                    <script>const x = a < b ? 1 : 2;</script>
                  </head>
                  <body>
                    <!-- page comment -->
                    <p>Hello &amp; &#x1F600;</p>
                    <![CDATA[raw <xml> & data]]>
                  </body>
                </html>
            """.trimIndent()
            val doc = SourceDocument("page.html", src)
            val tokens = HtmlAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

            expect(kinds).toContain(HtmlTokenKind.PI)
            expect(kinds).toContain(HtmlTokenKind.DOCTYPE)
            expect(kinds).toContain(HtmlTokenKind.RAW_TEXT)
            expect(kinds).toContain(HtmlTokenKind.COMMENT)
            expect(kinds).toContain(HtmlTokenKind.ENTITY_REF)
            expect(kinds).toContain(HtmlTokenKind.CDATA)
            expect(kinds).toContain(HtmlTokenKind.ATTR_VALUE)
        }

        it("maintains multiline rawtext and comment state across tokenizeLineRange") {
            val src = """
                <script>
                  const a = 1;
                </script>
                <!-- line 1
                line 2 -->
            """.trimIndent()
            val doc = SourceDocument("raw.html", src)

            val l0 = HtmlAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(HtmlLexer.MODE_RAWTEXT)
            expect(l0.endState.delimiter).toBe("script")

            val l1 = HtmlAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.tokens.kindAt(0)).toBe(HtmlTokenKind.RAW_TEXT)
            expect(l1.endState.primaryMode).toBe(HtmlLexer.MODE_RAWTEXT)

            val l2 = HtmlAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l1.endState)
            expect(l2.endState.primaryMode).toBe(HtmlLexer.MODE_DATA)

            val l3 = HtmlAstLanguagePlugin.tokenizeLineRange(doc, 3, 3, l2.endState)
            expect(l3.endState.primaryMode).toBe(HtmlLexer.MODE_COMMENT)

            val l4 = HtmlAstLanguagePlugin.tokenizeLineRange(doc, 4, 4, l3.endState)
            expect(l4.endState.primaryMode).toBe(HtmlLexer.MODE_DATA)
        }
    }

    describe("Parsing, SVG structural extraction, CST, error recovery, and incremental edits") {
        it("parses void tags, self-closing tags, and extracts SVG <svg>/<g>/<path id>/<defs> hierarchy") {
            val src = """
                <!DOCTYPE html>
                <html>
                  <head>
                    <meta charset="utf-8">
                    <link rel="stylesheet" href="app.css">
                  </head>
                  <body>
                    <img src="hero.png" alt=Hero>
                    <br>
                    <svg viewBox="0 0 24 24">
                      <defs>
                        <linearGradient id="grad1" />
                      </defs>
                      <g id="layer-main" class="icon primary">
                        <path id="arrow-path" d="M0 0 L10 10 Z" />
                      </g>
                    </svg>
                  </body>
                </html>
            """.trimIndent()
            val doc = SourceDocument("icon.html", src)
            val result = HtmlAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )

            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0).packed).toBe(TextRange.of(0, src.length).packed)

            val info = result.structuralInfo
            expect(info.imports.map { it.specifier }).toContain("app.css")
            expect(info.imports.map { it.specifier }).toContain("hero.png")

            val htmlSym = info.outlineSymbols.single { it.name == "html" }
            val bodySym = htmlSym.children.single { it.name == "body" }
            val svgSym = bodySym.children.single { it.name == "svg" }
            expect(svgSym.kind).toBe(AstOutlineSymbolKind.TAG)
            val defsSym = svgSym.children.single { it.name == "defs" }
            expect(defsSym.children.single().name).toBe("linearGradient#grad1")
            val gSym = svgSym.children.single { it.name == "g#layer-main" }
            expect(gSym.children.single().name).toBe("path#arrow-path")

            expect(info.foldingRanges.any { it.kind == AstFoldingKind.TAG }).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("recovers from unclosed tags and matches full parse on incremental edits") {
            val bad = """
                <div>
                  <span>unclosed
                </div>
            """.trimIndent()
            val badRes = HtmlAstLanguagePlugin.parse(SourceDocument("bad.html", bad))
            expect(badRes.hasErrors).toBe(true)
            expect(badRes.program!!.children.filterIsInstance<HtmlAstNode.ElementNode>().single().tagName).toBe("div")

            val initial = """
                <div id="box">
                  <p>hello</p>
                </div>
            """.trimIndent()
            val session = HtmlAstLanguagePlugin.createIncrementalSession(
                SourceDocument("box.html", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val idx = initial.indexOf("hello")
            val updated = session.applyEdit(AstIncrementalEdit(idx, idx + 5, "world"))
            val full = HtmlAstLanguagePlugin.parse(
                SourceDocument("box.html", updated.document.text),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            expect(updated.tokens!!.size).toBe(full.tokens!!.size)
            expect(updated.structuralInfo.outlineSymbols).toEqual(full.structuralInfo.outlineSymbols)
        }
    }
}
