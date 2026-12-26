package com.nexustools.knode.ast.go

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
val goAstSuite: JestSuiteNode = jestSuite("GoAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers Go plugin and resolves by id, extension, and mime type") {
            AstLanguageRegistry.clear()
            try {
                GoAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.GO)).toBe(GoAstLanguagePlugin)
                expect(AstLanguageRegistry.findByExtension("go")).toBe(GoAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("cmd/server/main.go")).toBe(GoAstLanguagePlugin)
                expect(AstLanguageRegistry.findByMimeType("text/x-go")).toBe(GoAstLanguagePlugin)
                expect(GoAstLanguagePlugin.dialectIds.contains("go1.24")).toBe(true)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 lexing and stateful tokenizeLineRange") {
        it("tokenizes Go 1.24 keywords, operators, raw backtick strings, runes, and numbers") {
            val src = """
                package main
                // line comment
                var ch = make(chan int, 2)
                const raw = `multi
                line`
                const hex = 0xFF_00
                const img = 1.5i
                const rn = '\n'
            """.trimIndent()
            val doc = SourceDocument("lex.go", src)
            val tokens = GoAstLanguagePlugin.tokenize(doc)

            expect(tokens.size).toBeGreaterThan(20)
            expect(tokens.kindAt(0)).toBe(GoTokenKind.KW_PACKAGE)
            expect(GoTokenKind.categoryOf(tokens.kindAt(0))).toBe(AstTokenCategory.KEYWORD)
            expect(tokens.sliceAt(0, doc)).toBe("package")

            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(GoTokenKind.LINE_COMMENT)
            expect(kinds).toContain(GoTokenKind.KW_CHAN)
            expect(kinds).toContain(GoTokenKind.RAW_STRING_LITERAL)
            expect(kinds).toContain(GoTokenKind.INT_LITERAL)
            expect(kinds).toContain(GoTokenKind.IMAG_LITERAL)
            expect(kinds).toContain(GoTokenKind.RUNE_LITERAL)
        }

        it("maintains multiline block comment and raw string state across tokenizeLineRange") {
            val src = """
                /* open block
                still inside comment */
                const s = `first
                second`
                var x := 1
            """.trimIndent()
            val doc = SourceDocument("multiline.go", src)

            val l0 = GoAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.tokens.size).toBe(1)
            expect(l0.tokens.kindAt(0)).toBe(GoTokenKind.BLOCK_COMMENT)
            expect(l0.endState.primaryMode).toBe(GoLexer.MODE_BLOCK_COMMENT)

            val l1 = GoAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.tokens.size).toBe(1)
            expect(l1.tokens.kindAt(0)).toBe(GoTokenKind.BLOCK_COMMENT)
            expect(l1.endState.primaryMode).toBe(GoLexer.MODE_NORMAL)

            val l2 = GoAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l1.endState)
            expect(l2.endState.primaryMode).toBe(GoLexer.MODE_RAW_STRING)

            val l3 = GoAstLanguagePlugin.tokenizeLineRange(doc, 3, 3, l2.endState)
            expect(l3.endState.primaryMode).toBe(GoLexer.MODE_NORMAL)

            val l4 = GoAstLanguagePlugin.tokenizeLineRange(doc, 4, 4, l3.endState)
            val l4Kinds = (0 until l4.tokens.size).map { l4.tokens.kindAt(it) }
            expect(l4Kinds).toContain(GoTokenKind.DEFINE)
        }
    }

    describe("Go 1.24 parsing, CST, structure extraction, and error recovery") {
        it("parses package, grouped imports, generics, struct tags, interfaces, receiver methods, channels, go/defer/select") {
            val src = """
                package worker

                import (
                    "context"
                    fmtAlias "fmt"
                    _ "net/http/pprof"
                )

                type Box[T any] = struct {
                    Value T `json:"value" db:"val"`
                    Name  string `json:"name"`
                }

                type Store[K comparable, V ~int | ~string] interface {
                    Get(key K) (V, error)
                }

                type Server struct {
                    jobs chan int
                }

                func (s *Server) Run(ctx context.Context) error {
                    defer close(s.jobs)
                    go func() {
                        s.jobs <- 42
                    }()
                    select {
                    case v := <-s.jobs:
                        _ = fmtAlias.Sprint(v)
                    case <-ctx.Done():
                        return ctx.Err()
                    default:
                        return nil
                    }
                    return nil
                }
            """.trimIndent()
            val doc = SourceDocument("worker.go", src)
            val result = GoAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST, collectComments = true)
            )

            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0).packed).toBe(TextRange.of(0, src.length).packed)

            val children = result.program!!.children
            val pkg = children.filterIsInstance<GoAstNode.PackageClause>().single()
            expect(pkg.name).toBe("worker")

            val imports = children.filterIsInstance<GoAstNode.ImportDecl>().single()
            expect(imports.isGrouped).toBe(true)
            expect(imports.specs).toHaveLength(3)
            expect(imports.specs[1].alias).toBe("fmtAlias")
            expect(imports.specs[1].path).toBe("fmt")
            expect(imports.specs[2].isBlankImport).toBe(true)

            val types = children.filterIsInstance<GoAstNode.TypeDecl>()
            expect(types).toHaveLength(3)
            val boxSpec = types[0].specs.single()
            expect(boxSpec.name).toBe("Box")
            expect(boxSpec.isAlias).toBe(true)
            expect(boxSpec.typeParams).toHaveLength(1)
            val boxStruct = boxSpec.typeRef as GoAstNode.StructTypeNode
            expect(boxStruct.fields[0].tag).toBe("""json:"value" db:"val"""")

            val storeSpec = types[1].specs.single()
            expect(storeSpec.typeParams).toHaveLength(2)
            val storeIface = storeSpec.typeRef as GoAstNode.InterfaceTypeNode
            expect(storeIface.members[0].name).toBe("Get")

            val runFunc = children.filterIsInstance<GoAstNode.FuncDecl>().single()
            expect(runFunc.name).toBe("Run")
            expect(runFunc.isMethod).toBe(true)
            expect(runFunc.isExported).toBe(true)
            expect(runFunc.receiver?.names).toEqual(listOf("s"))

            val info = result.structuralInfo
            expect(info.imports).toHaveLength(3)
            expect(info.exports.map { it.name }).toContain("Box")
            expect(info.exports.map { it.name }).toContain("Store")
            expect(info.exports.map { it.name }).toContain("Server")
            expect(info.outlineSymbols.any { it.kind == AstOutlineSymbolKind.METHOD && it.name == "Run" }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.IMPORTS }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.FUNCTION }).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("recovers from syntax errors and supports incremental editing matching full parse") {
            val badSrc = """
                package broken
                func incomplete( {
                }
                func validAfter() int {
                    return 7
                }
            """.trimIndent()
            val badRes = GoAstLanguagePlugin.parse(SourceDocument("broken.go", badSrc))
            expect(badRes.hasErrors).toBe(true)
            expect(badRes.diagnostics.isNotEmpty()).toBe(true)
            val funcs = badRes.program!!.children.filterIsInstance<GoAstNode.FuncDecl>()
            expect(funcs.any { it.name == "validAfter" }).toBe(true)

            val initial = """
                package main

                func add(a int, b int) int {
                    return a + b
                }
            """.trimIndent()
            val session = GoAstLanguagePlugin.createIncrementalSession(
                SourceDocument("calc.go", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val targetIdx = initial.indexOf("a + b")
            val updated = session.applyEdit(AstIncrementalEdit(targetIdx, targetIdx + 5, "a * b + 1"))
            val full = GoAstLanguagePlugin.parse(
                SourceDocument("calc.go", updated.document.text),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            expect(updated.tokens!!.size).toBe(full.tokens!!.size)
            for (i in 0 until full.tokens!!.size) {
                expect(updated.tokens!!.kindAt(i)).toBe(full.tokens!!.kindAt(i))
                expect(updated.tokens!!.rangeAt(i).packed).toBe(full.tokens!!.rangeAt(i).packed)
            }
            expect(updated.structuralInfo.outlineSymbols).toEqual(full.structuralInfo.outlineSymbols)
        }
    }
}
