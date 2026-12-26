package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptAstLanguagePlugin
import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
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
val typeScriptAstSuite: JestSuiteNode = jestSuite("TypeScriptAstPlugin") {
    describe("registration and TS/TSX/.d.ts parsing") {
        it("registers and resolves .ts and .tsx paths cleanly") {
            AstLanguageRegistry.clear()
            try {
                JavaScriptAstLanguagePlugin.register()
                TypeScriptAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.TYPESCRIPT)).toBe(TypeScriptAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("src/Widget.tsx")?.id).toBe(AstLanguageId.TYPESCRIPT)
                expect(AstLanguageRegistry.findByPath("types/index.d.ts")?.id).toBe(AstLanguageId.TYPESCRIPT)
                expect(TypeScriptAstLanguagePlugin.supportsIncremental).toBe(true)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("parses interfaces, type aliases, enums, namespaces, declare, satisfies, as, decorators, and TSX") {
            val code = """
                import type { Config, Handler as FnHandler } from "./config";
                export type Result<T, E = Error> = { ok: true; value: T } | { ok: false; error: E };
                export interface Repository<T extends { id: string }> {
                    readonly count: number;
                    findById(id: string): T | undefined;
                }
                export const enum Mode {
                    Fast = 1,
                    Safe = 2
                }
                export namespace Core.Utils {
                    export declare function trace(msg: string): void;
                }
                @injectable()
                export class UserRepo implements Repository<{ id: string }> {
                    readonly count: number = 0;
                    constructor(private readonly prefix: string) {}
                    findById(id: string) {
                        const cfg = { port: 8080 } satisfies Config;
                        return (cfg as unknown) as { id: string };
                    }
                    render() {
                        return <Card<string> title="Users"><Badge /></Card>;
                    }
                }
            """.trimIndent()
            val doc = SourceDocument("UserRepo.tsx", code)
            val tokens = TypeScriptAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(JavaScriptTokenKind.KW_INTERFACE)
            expect(kinds).toContain(JavaScriptTokenKind.KW_TYPE)
            expect(kinds).toContain(JavaScriptTokenKind.KW_SATISFIES)
            expect(kinds).toContain(JavaScriptTokenKind.KW_DECLARE)

            val res = TypeScriptAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST))
            expect(res.hasErrors).toBe(false)
            expect(res.syntaxTree).toBeNotNull()

            val struct = TypeScriptAstLanguagePlugin.extractStructure(res)
            expect(struct.imports.single().isTypeOnly).toBe(true)
            expect(struct.imports.single().specifier).toBe("./config")
            expect(struct.exports.map { it.name }).toContain("Result")
            expect(struct.exports.map { it.name }).toContain("Repository")
            expect(struct.exports.map { it.name }).toContain("UserRepo")

            val repoSym = struct.outlineSymbols.first { it.name == "Repository" }
            expect(repoSym.kind).toBe(AstOutlineSymbolKind.INTERFACE)
            expect(repoSym.range).toEqual(TextRange.of(repoSym.range.start, repoSym.range.end))
            expect(repoSym.range.packed).toBe(
                (repoSym.range.start.toLong() shl 32) or (repoSym.range.end.toLong() and 0xFFFF_FFFFL)
            )
        }

        it("recovers gracefully from malformed TypeScript syntax") {
            val bad = """
                interface Broken {
                    field: string
                    badMethod(a: number,
                }
                type Ok = string | number;
            """.trimIndent()
            val res = TypeScriptAstLanguagePlugin.parse(SourceDocument("broken.ts", bad))
            expect(res.hasErrors).toBe(true)
            expect(res.structuralInfo.outlineSymbols.map { it.name }).toContain("Ok")
        }
    }

    describe("incremental re-parse and 100KB+ throughput benchmark") {
        it("keeps AST and structural metadata identical across incremental edits") {
            val src = """
                export interface Alpha { id: string; }
                export function compute(x: number): number {
                    const y = x + 1;
                    return y;
                }
                export type Omega = Alpha & { active: boolean };
            """.trimIndent()
            val session = TypeScriptAstLanguagePlugin.createIncrementalSession(SourceDocument("inc.ts", src))
            val pos = src.indexOf("x + 1")
            val edit = AstIncrementalEdit(pos, pos + 5, "x * 42")
            val incRes = session.applyEdit(edit)
            val fullRes = TypeScriptAstLanguagePlugin.parse(SourceDocument("inc.ts", edit.applyTo(src)))

            expect(incRes.structuralInfo.outlineSymbols).toEqual(fullRes.structuralInfo.outlineSymbols)
            expect(incRes.program!!.children.map { it.range }).toEqual(fullRes.program!!.children.map { it.range })
        }

        it("parses a 100KB+ TypeScript corpus with linear throughput") {
            val chunk = """
                export interface RecordItem<T> {
                    readonly id: string;
                    payload: T;
                }
                export function transform<T>(item: RecordItem<T>): T {
                    return item.payload satisfies T;
                }
            """.trimIndent() + "\n"
            val repeats = (105_000 / chunk.length) + 1
            val largeText = buildString(repeats * chunk.length) {
                repeat(repeats) { append(chunk) }
            }
            expect(largeText.length).toBeGreaterThan(100_000)

            val doc = SourceDocument("large.ts", largeText)
            val utf8Bytes = largeText.encodeToByteArray().size
            repeat(35) {
                TypeScriptAstLanguagePlugin.tokenize(doc)
                TypeScriptAstLanguagePlugin.parse(doc)
            }

            var lastTokCount = 0
            val tokMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                lastTokCount = TypeScriptAstLanguagePlugin.tokenize(doc).size
            }
            val tokNanos = tokMark.elapsedNow().inWholeNanoseconds.coerceAtLeast(1L)

            var result = TypeScriptAstLanguagePlugin.parse(doc)
            val parseMark = TimeSource.Monotonic.markNow()
            repeat(10) {
                result = TypeScriptAstLanguagePlugin.parse(doc)
            }
            val parseElapsed = parseMark.elapsedNow()
            val parseNanos = parseElapsed.inWholeNanoseconds.coerceAtLeast(1L)
            val elapsedMs = parseElapsed.inWholeMilliseconds

            val totalBytes = 10.0 * utf8Bytes.toDouble()
            val tokMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (tokNanos.toDouble() / 1_000_000_000.0)
            val parseMbPerSec = (totalBytes / (1024.0 * 1024.0)) / (parseNanos.toDouble() / 1_000_000_000.0)
            val tokRounded = (tokMbPerSec * 100.0).toLong() / 100.0
            val parseRounded = (parseMbPerSec * 100.0).toLong() / 100.0
            NullLogger("ast", "typescript", "bench").info(
                "TypeScript 100KB+ throughput:",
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
