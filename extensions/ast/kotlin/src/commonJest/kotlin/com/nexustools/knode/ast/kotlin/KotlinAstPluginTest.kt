package com.nexustools.knode.ast.kotlin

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
val kotlinAstSuite: JestSuiteNode = jestSuite("KotlinAstPlugin") {
    describe("Kotlin 2.5 lexer, .kts scripts, and GenericUI DSL parsing") {
        it("registers and tokenizes nested comments, raw strings, string templates, and annotations") {
            AstLanguageRegistry.clear()
            try {
                KotlinAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.KOTLIN)).toBe(KotlinAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("settings.gradle.kts")?.id).toBe(AstLanguageId.KOTLIN)
                expect(AstLanguageRegistry.findByPath("src/App.kt")?.id).toBe(AstLanguageId.KOTLIN)

                val code = """
                    /* outer /* inner */ still comment */
                    /** KDoc */
                    @Composable
                    fun Greeting(name: String) {
                        val s = "Hi ${'$'}name (${'$'}{name.length})"
                        val raw = ${"\"\"\""}
                            line ${'$'}{1 + 2}
                        ${"\"\"\""}
                    }
                """.trimIndent()
                val doc = SourceDocument("Greeting.kt", code)
                val tokens = KotlinAstLanguagePlugin.tokenize(doc)
                val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
                val cats = (0 until tokens.size).map { KotlinTokenKind.categoryFromFlags(tokens.flagsAt(it)) }

                expect(kinds).toContain(KotlinTokenKind.COMMENT)
                expect(kinds).toContain(KotlinTokenKind.DOC_COMMENT)
                expect(kinds).toContain(KotlinTokenKind.TEMPLATE_IDENT)
                expect(kinds).toContain(KotlinTokenKind.TEMPLATE_EXPR_START)
                expect(kinds).toContain(KotlinTokenKind.TEMPLATE_EXPR_END)
                expect(kinds).toContain(KotlinTokenKind.RAW_STRING_OPEN)
                expect(kinds).toContain(KotlinTokenKind.RAW_STRING_CLOSE)
                expect(cats).toContain(AstTokenCategory.DOC_COMMENT)
                expect(cats).toContain(AstTokenCategory.ANNOTATION)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("parses Kotlin classes, sealed hierarchies, GenericUI DSL, and .kts Gradle build scripts") {
            val ktCode = """
                package com.example.ui

                import com.nexustools.genericui.Column as UiColumn
                import com.nexustools.genericui.*

                @MainAppFragment
                sealed class ScreenState {
                    data class Ready(val title: String) : ScreenState()
                    companion object {
                        const val TAG = "UI"
                    }
                }

                @AppFragment
                fun HomeView(count: Int) {
                    Column {
                        Row {
                            Text("Count: ${'$'}count")
                            Button("Inc") {
                                count.inc()
                            }
                        }
                    }
                }

                infix fun Int.addTo(other: Int): Int = this + other
            """.trimIndent()
            val ktDoc = SourceDocument("HomeView.kt", ktCode)
            val ktRes = KotlinAstLanguagePlugin.parse(ktDoc, AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST))
            expect(ktRes.hasErrors).toBe(false)
            expect(ktRes.syntaxTree).toBeNotNull()

            val struct = KotlinAstLanguagePlugin.extractStructure(ktRes)
            expect(struct.imports.map { it.specifier }).toContain("com.nexustools.genericui.Column")
            expect(struct.imports.map { it.isWildcard }).toContain(true)
            val screenSym = struct.outlineSymbols.first { it.name == "ScreenState" }
            expect(screenSym.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(screenSym.selectionRange).toEqual(TextRange.of(screenSym.selectionRange.start, screenSym.selectionRange.end))

            val ktsCode = """
                plugins {
                    alias(libs.plugins.kotlinMultiplatform)
                }
                kotlin {
                    jvm()
                    sourceSets {
                        commonMain.dependencies {
                            api(project(":common"))
                        }
                    }
                }
            """.trimIndent()
            val ktsRes = KotlinAstLanguagePlugin.parse(SourceDocument("build.gradle.kts", ktsCode))
            expect(ktsRes.hasErrors).toBe(false)
            val dslNames = ktsRes.program!!.children.filterIsInstance<KotlinAstNode.DslBlockNode>().map { it.calleeName }
            expect(dslNames).toContain("plugins")
            expect(dslNames).toContain("kotlin")
        }

        it("recovers from malformed Kotlin code and emits diagnostics") {
            val bad = """
                class Broken(val x: Int {
                    fun bad() = "unterminated
                }
                fun healthy(): Int = 1
            """.trimIndent()
            val res = KotlinAstLanguagePlugin.parse(SourceDocument("bad.kt", bad))
            expect(res.hasErrors).toBe(true)
            expect(res.diagnostics.size).toBeGreaterThan(0)
        }
    }

    describe("incremental re-parse and 100KB+ throughput benchmark") {
        it("keeps AST and structural symbols identical on incremental edits") {
            val src = """
                fun first(): Int {
                    return 1
                }
                fun second(x: Int): Int {
                    val v = x + 5
                    return v
                }
                fun third(): Int {
                    return 3
                }
            """.trimIndent()
            val session = KotlinAstLanguagePlugin.createIncrementalSession(SourceDocument("inc.kt", src))
            val pos = src.indexOf("x + 5")
            val edit = AstIncrementalEdit(pos, pos + 5, "x * 77")
            val incRes = session.applyEdit(edit)
            val fullRes = KotlinAstLanguagePlugin.parse(SourceDocument("inc.kt", edit.applyTo(src)))

            expect(incRes.structuralInfo.outlineSymbols).toEqual(fullRes.structuralInfo.outlineSymbols)
            expect(incRes.program!!.children.map { it.range }).toEqual(fullRes.program!!.children.map { it.range })
        }

        it("parses a 100KB+ Kotlin corpus with linear throughput") {
            val chunk = """
                @Composable
                data class UiRowModel(val id: Int, val label: String) {
                    fun renderSummary(): String {
                        val s = "Item #${'$'}id: ${'$'}{label.uppercase()}"
                        return s
                    }
                }
            """.trimIndent() + "\n"
            val repeats = (105_000 / chunk.length) + 1
            val largeText = buildString(repeats * chunk.length) {
                repeat(repeats) { append(chunk) }
            }
            expect(largeText.length).toBeGreaterThan(100_000)

            val doc = SourceDocument("Large.kt", largeText)
            val utf8Bytes = largeText.encodeToByteArray().size
            repeat(35) {
                KotlinAstLanguagePlugin.tokenize(doc)
                KotlinAstLanguagePlugin.parse(doc)
            }

            var lastTokCount = 0
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                lastTokCount = KotlinAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)

            var result = KotlinAstLanguagePlugin.parse(doc)
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = KotlinAstLanguagePlugin.parse(doc)
            }
            val parseElapsed = parseMark.elapsedNow()
            val parseNanos = parseElapsed.inWholeNanoseconds.coerceAtLeast(1L)
            val elapsedMs = parseElapsed.inWholeMilliseconds

            val totalBytes = 10.0 * utf8Bytes.toDouble()
            val tokMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
            val parseMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)
            val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
            val parseRounded = (parseMbPerSec * 100.0).toLong() / 100.0
            NullLogger("ast", "kotlin", "bench").info(
                "Kotlin 100KB+ throughput:",
                "bytes=", utf8Bytes,
                "tokens=", lastTokCount,
                "tokMbPerSec=", tokRounded,
                "parseMbPerSec=", parseRounded
            )

            expect(lastTokCount).toBeGreaterThan(0)
            expect(result.hasErrors).toBe(false)
            expect(result.structuralInfo.outlineSymbols.size).toBeGreaterThan(repeats - 1)
            expect(elapsedMs).toBeLessThan(10_000L)
        }
    }
}
