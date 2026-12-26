package com.nexustools.knode.ast.markdown

import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val markdownAstPluginSuite: JestSuiteNode = jestSuite("MarkdownAstLanguagePlugin") {
    describe("Registry and line-range lexing") {
        it("registers and resolves markdown extensions and README filenames") {
            AstLanguageRegistry.clear()
            try {
                MarkdownAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.MARKDOWN)?.displayName).toBe("Markdown")
                expect(AstLanguageRegistry.findByExtension("md")?.id).toBe(AstLanguageId.MARKDOWN)
                expect(AstLanguageRegistry.findByExtension("markdown")?.id).toBe(AstLanguageId.MARKDOWN)
                expect(AstLanguageRegistry.findByPath("/repo/README")?.id).toBe(AstLanguageId.MARKDOWN)
                expect(AstLanguageRegistry.findByMimeType("text/markdown")?.id).toBe(AstLanguageId.MARKDOWN)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tracks fenced code blocks across tokenizeLineRange") {
            val md = "```kotlin\nval x = 1\n```\nAfter"
            val doc = SourceDocument("doc.md", md)
            val l0 = MarkdownAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(MarkdownLexer.MODE_CODE_FENCE)
            expect(l0.endState.delimiter).toBe("```")
            val l1 = MarkdownAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.tokens.kindAt(0)).toBe(MarkdownTokenKind.CODE_FENCE_LINE)
            val l2 = MarkdownAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l1.endState)
            expect(l2.endState.primaryMode).toBe(MarkdownLexer.MODE_NORMAL)
        }
    }

    describe("CommonMark, GFM, frontmatter, and heading hierarchy") {
        it("builds nested heading outline hierarchy and parses frontmatter, fences, tables, tasks, and inlines") {
            val md = """
                ---
                title: KNode AST
                author: NexusTools
                ---
                # Root Title

                Intro with **bold**, *italic*, `code`, ~~old~~, [site](https://knode.dev "KNode"), ![logo](logo.png), and <https://example.org>.

                ## Architecture

                Setext Section
                --------------

                > Quoted insight

                - [x] Implement lexer
                - [ ] Implement parser

                | Module | Status |
                | :--- | :---: |
                | json | ready |
                | markdown | ready |

                ```kotlin
                fun greet() = "hi"
                ```

                ### Deep Subheading

                Paragraph under H3.

                ## Second Major Section

                Final note.
            """.trimIndent()

            val doc = SourceDocument("GUIDE.md", md)
            val result = MarkdownAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()

            val nodes = result.program!!.children
            val fm = nodes.filterIsInstance<MarkdownAstNode.FrontmatterNode>().single()
            expect(fm.rawContent.contains("title: KNode AST")).toBe(true)

            val fence = nodes.filterIsInstance<MarkdownAstNode.FencedCodeBlockNode>().single()
            expect(fence.language).toBe("kotlin")
            expect(fence.code).toBe("fun greet() = \"hi\"")
            expect(doc.slice(fence.codeRange)).toBe("fun greet() = \"hi\"")

            val table = nodes.filterIsInstance<MarkdownAstNode.TableNode>().single()
            expect(table.alignments).toEqual(
                listOf(MarkdownAstNode.TableAlignment.LEFT, MarkdownAstNode.TableAlignment.CENTER)
            )
            expect(table.rows).toHaveLength(2)

            val taskList = nodes.filterIsInstance<MarkdownAstNode.ListNode>().single()
            expect(taskList.items).toHaveLength(2)
            expect(taskList.items[0].isTask).toBe(true)
            expect(taskList.items[0].isChecked).toBe(true)
            expect(taskList.items[1].isChecked).toBe(false)

            val paragraph = nodes.filterIsInstance<MarkdownAstNode.ParagraphNode>().first()
            expect(paragraph.inlines.any { it is MarkdownAstNode.InlineNode.EmphasisNode && it.strong }).toBe(true)
            expect(paragraph.inlines.any { it is MarkdownAstNode.InlineNode.CodeSpanNode && it.code == "code" }).toBe(true)
            expect(paragraph.inlines.any { it is MarkdownAstNode.InlineNode.StrikethroughNode }).toBe(true)
            expect(paragraph.inlines.any { it is MarkdownAstNode.InlineNode.LinkNode && !it.isImage && it.url == "https://knode.dev" }).toBe(true)
            expect(paragraph.inlines.any { it is MarkdownAstNode.InlineNode.LinkNode && it.isImage && it.url == "logo.png" }).toBe(true)
            expect(paragraph.inlines.any { it is MarkdownAstNode.InlineNode.AutolinkNode && it.url == "https://example.org" }).toBe(true)

            val structure = MarkdownAstLanguagePlugin.extractStructure(result)
            val outline = structure.outlineSymbols
            // [0] frontmatter, [1] # Root Title
            expect(outline).toHaveLength(2)
            expect(outline[0].name).toBe("frontmatter")
            val h1 = outline[1]
            expect(h1.name).toBe("Root Title")
            expect(h1.detail).toBe("H1")
            expect(h1.kind).toBe(AstOutlineSymbolKind.SECTION)
            expect(h1.children).toHaveLength(3)

            val archH2 = h1.children[0]
            expect(archH2.name).toBe("Architecture")
            expect(archH2.detail).toBe("H2")
            // Contains Setext Section (H2? Wait: Setext ------ is H2, so Setext Section pops Architecture!)
            // Wait: Architecture is H2 and Setext Section is H2, so h1.children has Architecture, Setext Section (with Deep Subheading), Second Major Section -> 3 children!
            expect(h1.children.map { it.name }).toEqual(
                listOf("Architecture", "Setext Section", "Second Major Section")
            )
            expect(h1.children[1].children[0].name).toBe("Deep Subheading")
            expect(h1.children[1].children[0].detail).toBe("H3")

            expect(structure.bracketPairs.size >= 4).toBe(true)
            expect(structure.foldingRanges.size >= 6).toBe(true)
        }
    }

    describe("Error recovery and incremental edits") {
        it("reports unclosed frontmatter and unclosed code fences cleanly") {
            val brokenFence = "# Header\n```rust\nfn main() {}"
            val res1 = MarkdownAstLanguagePlugin.parse(SourceDocument("broken.md", brokenFence))
            expect(res1.hasErrors).toBe(true)
            expect(res1.diagnostics.any { it.code == "MD_UNCLOSED_CODE_FENCE" }).toBe(true)

            val brokenFm = "---\nkey: val"
            val res2 = MarkdownAstLanguagePlugin.parse(SourceDocument("fm.md", brokenFm))
            expect(res2.hasErrors).toBe(true)
            expect(res2.diagnostics.any { it.code == "MD_UNCLOSED_FRONTMATTER" }).toBe(true)
        }

        it("updates heading ranges incrementally across edits") {
            val initial = "# One\n\n## Two\n\nText"
            val session = MarkdownAstLanguagePlugin.createIncrementalSession(
                SourceDocument("notes.md", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val off = initial.indexOf("One")
            val updated = session.applyEdit(AstIncrementalEdit(off, off + 3, "FirstHeading"))
            val fresh = MarkdownAstLanguagePlugin.parse(
                SourceDocument("notes.md", "# FirstHeading\n\n## Two\n\nText"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            val uTwo = updated.structuralInfo.outlineSymbols[0].children[0]
            val fTwo = fresh.structuralInfo.outlineSymbols[0].children[0]
            expect(uTwo.range.packed).toBe(fTwo.range.packed)
            expect(uTwo.selectionRange).toEqual(fTwo.selectionRange)
        }
    }
}
