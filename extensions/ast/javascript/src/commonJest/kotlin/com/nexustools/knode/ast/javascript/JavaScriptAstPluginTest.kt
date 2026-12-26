package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.model.AstException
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
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val javaScriptAstSuite: JestSuiteNode = jestSuite("JavaScriptAstPlugin") {
    describe("registration and Layer 0 tokenization") {
        it("registers idempotently and resolves by id, extension, and mime type") {
            AstLanguageRegistry.clear()
            try {
                JavaScriptAstLanguagePlugin.register()
                JavaScriptAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.JAVASCRIPT)).toBe(JavaScriptAstLanguagePlugin)
                expect(AstLanguageRegistry.findByExtension("mjs")?.id).toBe(AstLanguageId.JAVASCRIPT)
                expect(AstLanguageRegistry.findByPath("app/Button.jsx")?.id).toBe(AstLanguageId.JAVASCRIPT)
                expect(AstLanguageRegistry.findByMimeType("text/javascript")?.id).toBe(AstLanguageId.JAVASCRIPT)
                expect(JavaScriptAstLanguagePlugin.supportsIncremental).toBe(true)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tokenizes nested template literals, regex vs division, private fields, decorators, and enforces budgetCheck") {
            val code = """
                #!/usr/bin/env node
                @sealed
                class Store {
                    #count = 0x10_FFn;
                    ratio(a, b) {
                        const div = a / b / 2;
                        if (a > 0) /hello\/[a-z]+\/world/gi.test("x");
                        const msg = `outer ${'$'}{`inner ${'$'}{this.#count + 1}`} end`;
                        return div + msg.length;
                    }
                }
            """.trimIndent()
            val doc = SourceDocument("store.js", code)
            val tokens = JavaScriptAstLanguagePlugin.tokenize(doc)

            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            val cats = (0 until tokens.size).map { JavaScriptTokenKind.categoryFromFlags(tokens.flagsAt(it)) }
            expect(kinds).toContain(JavaScriptTokenKind.SHEBANG)
            expect(kinds).toContain(JavaScriptTokenKind.AT)
            expect(kinds).toContain(JavaScriptTokenKind.PRIVATE_IDENT)
            expect(kinds).toContain(JavaScriptTokenKind.REGEX)
            expect(kinds).toContain(JavaScriptTokenKind.SLASH)
            expect(kinds).toContain(JavaScriptTokenKind.TEMPLATE_HEAD)
            expect(kinds).toContain(JavaScriptTokenKind.TEMPLATE_EXPR_START)
            expect(kinds).toContain(JavaScriptTokenKind.TEMPLATE_EXPR_END)
            expect(kinds).toContain(JavaScriptTokenKind.TEMPLATE_TAIL)
            expect(cats).toContain(AstTokenCategory.REGEX)
            expect(cats).toContain(AstTokenCategory.PROPERTY_IDENTIFIER)

            val line0 = JavaScriptAstLanguagePlugin.tokenizeLineRange(doc, 0, 2)
            expect(line0.tokens.size).toBeGreaterThan(0)

            var budgetCalls = 0
            val longSource = SourceDocument("budget.js", "const x = " + "1 + ".repeat(400) + "0;")
            expect {
                JavaScriptAstLanguagePlugin.tokenize(
                    longSource,
                    AstParseOptions(budgetCheck = {
                        budgetCalls++
                        if (budgetCalls >= 2) throw AstException("Budget exceeded", code = "AST_BUDGET")
                    })
                )
            }.toThrow(AstException::class)
        }
    }

    describe("AST parsing, structural extraction, JSX, CommonJS/ESM, and error recovery") {
        it("parses ESM, CommonJS, JSX, classes, and validates TextRange packed equality") {
            val code = """
                /** Module doc */
                import DefaultMod, { foo as bar } from "./mod.js";
                const fs = require("node:fs");

                @component
                export class Panel extends BasePanel {
                    #items = [];
                    constructor(props) { super(props); }
                    async render() {
                        return <div className="box"><span>{this.#items.length}</span></div>;
                    }
                }

                export function helper(a, ...rest) {
                    return a + rest.length;
                }
                module.exports = { Panel, helper };
            """.trimIndent()
            val doc = SourceDocument("panel.jsx", code)
            val compact = JavaScriptAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.COMPACT_AST))
            expect(compact.syntaxTree).toBeNull()
            expect(compact.hasErrors).toBe(false)

            val struct = JavaScriptAstLanguagePlugin.extractStructure(compact)
            expect(struct.imports.map { it.specifier }).toContain("./mod.js")
            expect(struct.imports.map { it.specifier }).toContain("node:fs")
            expect(struct.exports.map { it.name }).toContain("Panel")
            expect(struct.exports.map { it.name }).toContain("helper")
            expect(struct.exports.map { it.name }).toContain("default")

            val panelSym = struct.outlineSymbols.first { it.name == "Panel" }
            expect(panelSym.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(panelSym.children.map { it.name }).toContain("#items")
            expect(panelSym.children.map { it.name }).toContain("render")
            expect(panelSym.selectionRange).toEqual(TextRange.of(panelSym.selectionRange.start, panelSym.selectionRange.end))
            expect(panelSym.selectionRange.packed).toBe(
                (panelSym.selectionRange.start.toLong() shl 32) or (panelSym.selectionRange.end.toLong() and 0xFFFF_FFFFL)
            )

            val full = JavaScriptAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST))
            expect(full.syntaxTree).toBeNotNull()
            expect(full.syntaxTree!!.nodeCount).toBeGreaterThan(10)
        }

        it("recovers cleanly from malformed syntax and emits diagnostics") {
            val bad = """
                function broken(a, {
                    const x = "unterminated
                    return /unclosed[abc;
                }
                function healthy() { return 42; }
            """.trimIndent()
            val res = JavaScriptAstLanguagePlugin.parse(SourceDocument("bad.js", bad))
            expect(res.hasErrors).toBe(true)
            expect(res.diagnostics.size).toBeGreaterThan(0)
            val outlineNames = res.structuralInfo.outlineSymbols.map { it.name }
            expect(outlineNames).toContain("healthy")
        }
    }

    describe("incremental re-parse and 100KB+ throughput benchmark") {
        it("produces identical structure on incremental edits") {
            val src = """
                function first() {
                    return 1;
                }
                function middle(x) {
                    const y = x + 10;
                    return y;
                }
                function last() {
                    return 3;
                }
            """.trimIndent()
            val doc = SourceDocument("inc.js", src)
            val session = JavaScriptAstLanguagePlugin.createIncrementalSession(doc)
            val targetIdx = src.indexOf("x + 10")
            val edit = AstIncrementalEdit(targetIdx, targetIdx + 6, "x * 200")
            val incRes = session.applyEdit(edit)
            val fullRes = JavaScriptAstLanguagePlugin.parse(SourceDocument("inc.js", edit.applyTo(src)))

            expect(incRes.structuralInfo.outlineSymbols).toEqual(fullRes.structuralInfo.outlineSymbols)
            expect(incRes.tokens!!.size).toBe(fullRes.tokens!!.size)
            expect(incRes.program!!.children.map { it.range }).toEqual(fullRes.program!!.children.map { it.range })
        }

        it("parses a 100KB+ realistic JavaScript corpus with linear throughput") {
            val chunk = """
                export class ServiceItem {
                    #value = 1;
                    compute(a, b) {
                        const res = `val=${'$'}{a + b}`;
                        return res.length + this.#value;
                    }
                }
                export function processBatch(items) {
                    return items.map((x) => x * 2).filter((x) => /\\d+/.test(String(x)));
                }
            """.trimIndent() + "\n"
            val repeats = (105_000 / chunk.length) + 1
            val largeText = buildString(repeats * chunk.length) {
                repeat(repeats) { append(chunk) }
            }
            expect(largeText.length).toBeGreaterThan(100_000)

            val doc = SourceDocument("large.js", largeText)
            val utf8Bytes = largeText.encodeToByteArray().size
            repeat(35) {
                JavaScriptAstLanguagePlugin.tokenize(doc)
                JavaScriptAstLanguagePlugin.parse(doc)
            }

            var lastTokCount = 0
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                lastTokCount = JavaScriptAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)

            var result = JavaScriptAstLanguagePlugin.parse(doc)
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = JavaScriptAstLanguagePlugin.parse(doc)
            }
            val parseElapsed = parseMark.elapsedNow()
            val parseNanos = parseElapsed.inWholeNanoseconds.coerceAtLeast(1L)
            val elapsedMs = parseElapsed.inWholeMilliseconds

            val totalBytes = 10.0 * utf8Bytes.toDouble()
            val tokMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
            val parseMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)
            val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
            val parseRounded = (parseMbPerSec * 100.0).toLong() / 100.0
            NullLogger("ast", "javascript", "bench").info(
                "JavaScript 100KB+ throughput:",
                "bytes=", utf8Bytes,
                "tokens=", lastTokCount,
                "tokMbPerSec=", tokRounded,
                "parseMbPerSec=", parseRounded
            )

            expect(lastTokCount).toBeGreaterThan(0)
            expect(result.hasErrors).toBe(false)
            expect(result.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats)
            expect(elapsedMs).toBeLessThan(10_000L)
        }
    }
}
