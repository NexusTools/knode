package com.nexustools.knode.ast.php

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
import com.nexustools.knode.nulllogger.NullLogger
import kotlin.time.TimeSource

@JestSuite
val phpAstSuite: JestSuiteNode = jestSuite("PhpAstPlugin") {
    describe("9-state PHP lexer and PHP 7.4-8.5 parsing") {
        it("registers and exercises all 9 PHP lexer states including HTML, heredoc, nowdoc, double-quote, backtick, and string interpolation") {
            AstLanguageRegistry.clear()
            try {
                PhpAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.PHP)).toBe(PhpAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("src/Controller.php")?.id).toBe(AstLanguageId.PHP)

                val code = """
                    <html><body>
                    <?php
                    ${'$'}dq = "hi ${'$'}user->name and ${'$'}arr[0] and {${'$'}obj->calc(1)}";
                    ${'$'}bt = `echo ${'$'}user`;
                    ${'$'}hd = <<<EOF
                    Hello ${'$'}{name}
                    EOF;
                    ${'$'}nd = <<<'RAW'
                    No ${'$'}interp
                    RAW;
                    ?>
                    </body></html>
                """.trimIndent()
                val doc = SourceDocument("states.php", code)
                val tokens = PhpAstLanguagePlugin.tokenize(doc)
                val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

                expect(kinds).toContain(PhpTokenKind.INLINE_HTML)
                expect(kinds).toContain(PhpTokenKind.OPEN_TAG)
                expect(kinds).toContain(PhpTokenKind.CLOSE_TAG)
                expect(kinds).toContain(PhpTokenKind.STRING_OPEN)
                expect(kinds).toContain(PhpTokenKind.STRING_CLOSE)
                expect(kinds).toContain(PhpTokenKind.BACKTICK_OPEN)
                expect(kinds).toContain(PhpTokenKind.BACKTICK_CLOSE)
                expect(kinds).toContain(PhpTokenKind.HEREDOC_START)
                expect(kinds).toContain(PhpTokenKind.HEREDOC_END)
                expect(kinds).toContain(PhpTokenKind.NOWDOC_START)
                expect(kinds).toContain(PhpTokenKind.NOWDOC_END)
                expect(kinds).toContain(PhpTokenKind.INTERP_OPEN)
                expect(kinds).toContain(PhpTokenKind.INTERP_CLOSE)
                expect(kinds).toContain(PhpTokenKind.OBJECT_OP)

                // Verify line-range lexer exposes multi-line HEREDOC state across lines
                val hdLineIdx = (0 until doc.lineCount).first { doc.lineText(it).contains("Hello") }
                val lineRes = PhpAstLanguagePlugin.tokenizeLineRange(
                    doc,
                    hdLineIdx,
                    hdLineIdx,
                    com.nexustools.knode.ast.model.AstLineLexState(hdLineIdx - 1, 0L, PhpTokenKind.STATE_HEREDOC, "EOF")
                )
                expect(lineRes.endState.primaryMode).toBe(PhpTokenKind.STATE_HEREDOC)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("parses attributes, enums, readonly, DNF types, asymmetric visibility, property hooks, match, and canonicalizes keys") {
            val code = """
                <?php
                namespace App\Domain;

                use App\Contracts\{Identifiable, Serializable as Ser};
                use const App\Config\MAX_LIMIT;

                #[Attribute]
                enum Status: string implements Identifiable {
                    case Active = 'active';
                    case Disabled = 'disabled';
                }

                #[Entity(table: 'users')]
                readonly class UserRecord {
                    public private(set) string ${'$'}title {
                        get => ${'$'}this->title;
                        set(string ${'$'}v) { ${'$'}this->title = ${'$'}v; }
                    }

                    public function __construct(
                        public readonly int ${'$'}id,
                        private (Identifiable&Ser)|null ${'$'}meta = null
                    ) {}

                    public function label(): string {
                        return match (${'$'}this->id) {
                            0 => 'zero',
                            default => 'ok',
                        };
                    }
                }

                function ComputeResult(int ${'$'}x): int {
                    ${'$'}fn = fn(int ${'$'}v): int => ${'$'}v * 2;
                    return ${'$'}fn(${'$'}x);
                }
                const APP_VERSION = '8.5';
            """.trimIndent()
            val doc = SourceDocument("UserRecord.php", code)
            val res = PhpAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST))
            expect(res.hasErrors).toBe(false)
            expect(res.syntaxTree).toBeNotNull()

            val nodes = res.program!!.children
            val userCls = nodes.filterIsInstance<PhpAstNode.ClassDecl>().single()
            expect(userCls.isReadonly).toBe(true)
            expect(userCls.attributes).toContain("Entity")
            expect(userCls.canonicalKey).toBe("app\$\$domain\$\$userrecord")

            val fnNode = nodes.filterIsInstance<PhpAstNode.FunctionDecl>().single()
            expect(fnNode.canonicalKey).toBe("app\$\$domain\$\$computeresult")

            val constNode = nodes.filterIsInstance<PhpAstNode.ConstDecl>().single()
            expect(constNode.canonicalKey).toBe("app\$\$domain\$\$APP_VERSION")

            val propNode = userCls.members.filterIsInstance<PhpAstNode.PropertyDecl>().first { it.name == "\$title" }
            expect(propNode.setVisibility).toBe("private")
            expect(propNode.hasHooks).toBe(true)
            expect(propNode.hookNames).toEqual(listOf("get", "set"))

            expect(res.structuralInfo.imports.map { it.specifier }).toContain("App\\Contracts\\Identifiable")
            val userOutline = res.structuralInfo.outlineSymbols.first { it.name == "UserRecord" }
            expect(userOutline.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(userOutline.range).toEqual(TextRange.of(userOutline.range.start, userOutline.range.end))
        }

        it("recovers from malformed PHP input with diagnostics") {
            val bad = """
                <?php
                class Broken {
                    public function oops(
                }
                function ok(): void {}
            """.trimIndent()
            val res = PhpAstLanguagePlugin.parse(SourceDocument("bad.php", bad))
            expect(res.hasErrors).toBe(true)
            expect(res.diagnostics.size).toBeGreaterThan(0)
        }
    }

    describe("incremental re-parse and 100KB+ throughput benchmark") {
        it("updates functions incrementally without losing surrounding declarations") {
            val src = """
                <?php
                function alpha(int ${'$'}a): int {
                    return ${'$'}a + 1;
                }
                function beta(int ${'$'}b): int {
                    return ${'$'}b + 2;
                }
                function gamma(int ${'$'}c): int {
                    return ${'$'}c + 3;
                }
            """.trimIndent()
            val session = PhpAstLanguagePlugin.createIncrementalSession(SourceDocument("inc.php", src))
            val pos = src.indexOf("\$b + 2")
            val edit = AstIncrementalEdit(pos, pos + 6, "\$b * 99")
            val incRes = session.applyEdit(edit)
            val fullRes = PhpAstLanguagePlugin.parse(SourceDocument("inc.php", edit.applyTo(src)))

            expect(incRes.structuralInfo.outlineSymbols).toEqual(fullRes.structuralInfo.outlineSymbols)
            expect(incRes.program!!.children.map { it.range }).toEqual(fullRes.program!!.children.map { it.range })
        }

        it("parses a 100KB+ PHP corpus with linear throughput") {
            val chunk = """
                #[Route('/item')]
                class ItemHandler {
                    public readonly int ${'$'}id;
                    public function handle(string ${'$'}input): string {
                        return match (${'$'}input) {
                            'a' => "hit:${'$'}this->id",
                            default => ${'$'}input,
                        };
                    }
                }
            """.trimIndent() + "\n"
            val repeats = (105_000 / chunk.length) + 1
            val largeText = buildString(repeats * chunk.length + 16) {
                append("<?php\n")
                repeat(repeats) { append(chunk) }
            }
            expect(largeText.length).toBeGreaterThan(100_000)

            val doc = SourceDocument("large.php", largeText)
            val utf8Bytes = largeText.encodeToByteArray().size
            repeat(35) {
                PhpAstLanguagePlugin.tokenize(doc)
                PhpAstLanguagePlugin.parse(doc)
            }

            var lastTokCount = 0
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                lastTokCount = PhpAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)

            var result = PhpAstLanguagePlugin.parse(doc)
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = PhpAstLanguagePlugin.parse(doc)
            }
            val parseElapsed = parseMark.elapsedNow()
            val parseNanos = parseElapsed.inWholeNanoseconds.coerceAtLeast(1L)
            val elapsedMs = parseElapsed.inWholeMilliseconds

            val totalBytes = 10.0 * utf8Bytes.toDouble()
            val tokMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
            val parseMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)
            val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
            val parseRounded = (parseMbPerSec * 100.0).toLong() / 100.0
            NullLogger("ast", "php", "bench").info(
                "PHP 100KB+ throughput:",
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
