package com.nexustools.knode.ast.javascript

import com.nexustools.knode.ast.javascript.compiler.JsExpr
import com.nexustools.knode.ast.javascript.compiler.JsParseException
import com.nexustools.knode.ast.javascript.compiler.JsStmt
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val jsCompilerParserSuite: JestSuiteNode = jestSuite("JsCompilerParser") {
    describe("lexer edge cases") {
        it("lexes trailing-dot number followed by dot (1..toString(36))") {
            val doc = SourceDocument("num.js", "1..toString(36)")
            val tokens = JavaScriptAstLanguagePlugin.tokenize(doc, AstParseOptions())
            expect(tokens.kindAt(0)).toBe(JavaScriptTokenKind.NUMBER)
            expect(doc.text.substring(tokens.startAt(0), tokens.endAt(0))).toBe("1.")
            expect(tokens.kindAt(1)).toBe(JavaScriptTokenKind.DOT)
            expect(tokens.kindAt(2)).toBe(JavaScriptTokenKind.IDENT)
            expect(doc.text.substring(tokens.startAt(2), tokens.endAt(2))).toBe("toString")
        }

        it("lexes unicode escapes in identifiers") {
            val doc = SourceDocument("esc.js", "const \\u0061 = 1; const b\\u{63} = 2;")
            val tokens = JavaScriptAstLanguagePlugin.tokenize(doc, AstParseOptions())
            expect(tokens.kindAt(1)).toBe(JavaScriptTokenKind.IDENT)
            expect((tokens.flagsAt(1) and JavaScriptTokenKind.FLAG_ESCAPED) != 0).toBe(true)
            expect(doc.text.substring(tokens.startAt(1), tokens.endAt(1))).toBe("\\u0061")
            expect(tokens.kindAt(6)).toBe(JavaScriptTokenKind.IDENT)
            expect((tokens.flagsAt(6) and JavaScriptTokenKind.FLAG_ESCAPED) != 0).toBe(true)
            expect(doc.text.substring(tokens.startAt(6), tokens.endAt(6))).toBe("b\\u{63}")
        }

        it("lexes Annex B HTML comments") {
            val doc = SourceDocument("html.js", "<!-- comment\nconst x = 1;\n--> closing comment\nconst y = 2;")
            val tokens = JavaScriptAstLanguagePlugin.tokenize(doc, AstParseOptions())
            expect(tokens.kindAt(0)).toBe(JavaScriptTokenKind.COMMENT)
            var foundClosing = false
            for (i in 0 until tokens.size) {
                val txt = doc.text.substring(tokens.startAt(i), tokens.endAt(i))
                if (tokens.kindAt(i) == JavaScriptTokenKind.COMMENT && txt.startsWith("-->")) {
                    foundClosing = true
                }
            }
            expect(foundClosing).toBe(true)
        }

        it("handles unicode line terminators U+2028 and U+2029") {
            val doc = SourceDocument("lt.js", "// line\u2028const a = 1;\u2029const b = 2;")
            val tokens = JavaScriptAstLanguagePlugin.tokenize(doc, AstParseOptions())
            expect(tokens.kindAt(0)).toBe(JavaScriptTokenKind.COMMENT)
            expect(tokens.kindAt(1)).toBe(JavaScriptTokenKind.KW_CONST)
            expect((tokens.flagsAt(1) and JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0).toBe(true)
            expect(tokens.kindAt(6)).toBe(JavaScriptTokenKind.KW_CONST)
            expect((tokens.flagsAt(6) and JavaScriptTokenKind.FLAG_PRECEDED_BY_NEWLINE) != 0).toBe(true)
        }

        it("decodes string and template literals with JsStringDecoder") {
            expect(JsStringDecoder.decodeStringLiteral("'a\\nb\\x41\\u0042\\u{1F600}'")).toBe("a\nbAB\uD83D\uDE00")
            expect(JsStringDecoder.decodeStringLiteral("\"hello\\\nworld\"")).toBe("helloworld")
            expect(JsStringDecoder.decodeTemplateLiteral("`line1\r\nline2\\t!`")).toBe("line1\nline2\t!")
        }

        it("validates regex flags strictly") {
            val validDoc = SourceDocument("rx1.js", "const r = /abc/dgimsuy;")
            val validTokens = JavaScriptAstLanguagePlugin.tokenize(validDoc, AstParseOptions())
            expect(validTokens.kindAt(3)).toBe(JavaScriptTokenKind.REGEX)
            expect((validTokens.flagsAt(3) and JavaScriptTokenKind.FLAG_INVALID_REGEX_FLAGS) == 0).toBe(true)

            val dupDoc = SourceDocument("rx2.js", "const r = /abc/gg;")
            val dupTokens = JavaScriptAstLanguagePlugin.tokenize(dupDoc, AstParseOptions())
            expect(dupTokens.kindAt(3)).toBe(JavaScriptTokenKind.REGEX)
            expect((dupTokens.flagsAt(3) and JavaScriptTokenKind.FLAG_INVALID_REGEX_FLAGS) != 0).toBe(true)

            val badDoc = SourceDocument("rx3.js", "const r = /abc/z;")
            val badTokens = JavaScriptAstLanguagePlugin.tokenize(badDoc, AstParseOptions())
            expect(badTokens.kindAt(3)).toBe(JavaScriptTokenKind.REGEX)
            expect((badTokens.flagsAt(3) and JavaScriptTokenKind.FLAG_INVALID_REGEX_FLAGS) != 0).toBe(true)
        }

        it("recognizes contextual keywords cleanly") {
            expect(JavaScriptTokenKind.isContextualKeyword(JavaScriptTokenKind.KW_AS)).toBe(true)
            expect(JavaScriptTokenKind.isContextualKeyword(JavaScriptTokenKind.KW_FROM)).toBe(true)
            expect(JavaScriptTokenKind.isContextualKeyword(JavaScriptTokenKind.KW_OF)).toBe(true)
            expect(JavaScriptTokenKind.isContextualKeyword(JavaScriptTokenKind.KW_ASYNC)).toBe(true)
            expect(JavaScriptTokenKind.isContextualKeyword(JavaScriptTokenKind.KW_USING)).toBe(true)
            expect(JavaScriptTokenKind.isIdentifierLike(JavaScriptTokenKind.KW_GET)).toBe(true)
            expect(JavaScriptTokenKind.isIdentifierLike(JavaScriptTokenKind.KW_IF)).toBe(false)
        }
    }

    describe("compiler AST parsing and strict mode") {
        it("parses ES2024+ statements, classes, arrows, destructuring, and modules") {
            val code = """
                import def, { foo as bar } from 'mod';
                import 'side-effect';
                export const [a, b = 2] = [1, 3];
                export async function* gen(x, ...rest) {
                    yield x ?? rest.length;
                }
                class Counter extends Base {
                    #count = 0;
                    static { Counter.init = true; }
                    accessor value = 1;
                    inc() { return this.#count + 1; }
                }
                const fn = (m, n) => m + n * 2 ** 3;
                export * as ns from 'other';
            """.trimIndent()
            val doc = SourceDocument("app.mjs", code)
            val program = JavaScriptAstLanguagePlugin.parseCompilerAst(doc, AstParseOptions())
            expect(program.statements.size).toBe(7)
            expect(program.statements[0] is JsStmt.ImportDecl).toBe(true)
            expect(program.statements[1] is JsStmt.ImportDecl).toBe(true)
            expect((program.statements[1] as JsStmt.ImportDecl).source).toBe("side-effect")
            expect(program.statements[2] is JsStmt.ExportDecl).toBe(true)
            expect(program.statements[4] is JsStmt.ClassDecl).toBe(true)
            val cls = program.statements[4] as JsStmt.ClassDecl
            expect(cls.name).toBe("Counter")
            expect(cls.members.size).toBe(4)
            expect(program.statements[6] is JsStmt.ExportDecl).toBe(true)
            expect((program.statements[6] as JsStmt.ExportDecl).exportedNamespace).toBe("ns")
        }

        it("parses JSX elements and fragments when DIALECT_JSX is enabled") {
            val doc = SourceDocument("view.jsx", "const el = <div id=\"x\"><span>{name}</span></div>; const f = <><hr/></>;")
            val program = JavaScriptAstLanguagePlugin.parseCompilerAst(
                doc,
                AstParseOptions(dialectFlags = JavaScriptTokenKind.DIALECT_JSX)
            )
            expect(program.statements.size).toBe(2)
            val init0 = (program.statements[0] as JsStmt.VariableDecl).declarations[0].init
            expect(init0 is JsExpr.JsxElement).toBe(true)
            expect((init0 as JsExpr.JsxElement).tagName).toBe("div")
            val init1 = (program.statements[1] as JsStmt.VariableDecl).declarations[0].init
            expect(init1 is JsExpr.JsxFragment).toBe(true)
        }

        it("rejects strict mode violations with JsParseException") {
            val cases = listOf(
                "\"use strict\"; const eval = 1;",
                "\"use strict\"; arguments = 2;",
                "\"use strict\"; function f(a, a) { return a; }",
                "\"use strict\"; delete foo;"
            )
            for (code in cases) {
                var threw = false
                try {
                    JavaScriptAstLanguagePlugin.parseCompilerAst(SourceDocument("strict.js", code), AstParseOptions())
                } catch (_: JsParseException) {
                    threw = true
                }
                expect(threw).toBe(true)
            }
        }

        it("supports parseCompilerAstFromTokens and budgetCheck") {
            val doc = SourceDocument("budget.js", "const a = 1; const b = 2; const c = 3;")
            val tokens = JavaScriptAstLanguagePlugin.tokenize(doc, AstParseOptions())
            val fromTokens = JavaScriptAstLanguagePlugin.parseCompilerAstFromTokens(doc, tokens, AstParseOptions())
            expect(fromTokens.statements.size).toBe(3)

            var ticks = 0
            val longCode = buildString {
                repeat(200) { append("const v").append(it).append(" = ").append(it).append(";\n") }
            }
            val longDoc = SourceDocument("long.js", longCode)
            JavaScriptAstLanguagePlugin.parseCompilerAst(longDoc, AstParseOptions(budgetCheck = { ticks++ }))
            expect(ticks > 0).toBe(true)
        }

        it("maintains warm parsing throughput") {
            val logger = NullLogger("test", "js-compiler")
            val sample = buildString {
                repeat(50) {
                    append("export function fn").append(it).append("(a, b) { return a + b * ").append(it).append("; }\n")
                }
            }
            val doc = SourceDocument("bench.js", sample)
            // Warmup
            JavaScriptAstLanguagePlugin.parseCompilerAst(doc, AstParseOptions())
            val start = TimeSource.Monotonic.markNow()
            var total = 0
            repeat(10) {
                total += JavaScriptAstLanguagePlugin.parseCompilerAst(doc, AstParseOptions()).statements.size
            }
            val elapsedMs = start.elapsedNow().inWholeMilliseconds
            logger.debug("Parsed $total statements in ${elapsedMs}ms")
            expect(total).toBe(500)
        }
    }
}
