package com.nexustools.knode.ast.swift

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
val swiftAstSuite: JestSuiteNode = jestSuite("SwiftAstPlugin") {
    describe("Swift 6 lexer and parser") {
        it("registers and tokenizes raw strings, multiline strings, nested comments, and directives") {
            AstLanguageRegistry.clear()
            try {
                SwiftAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.SWIFT)).toBe(SwiftAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("Sources/App/Main.swift")?.id).toBe(AstLanguageId.SWIFT)

                val code = """
                    /* outer /* inner */ end */
                    /// Doc line
                    #if canImport(SwiftUI)
                    let raw = #"Hello \#(name)!"#
                    let ml = ${"\"\"\""}
                        multi line
                        ${"\"\"\""}
                    #endif
                """.trimIndent()
                val doc = SourceDocument("Main.swift", code)
                val tokens = SwiftAstLanguagePlugin.tokenize(doc)
                val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
                val cats = (0 until tokens.size).map { SwiftTokenKind.categoryFromFlags(tokens.flagsAt(it)) }

                expect(kinds).toContain(SwiftTokenKind.COMMENT)
                expect(kinds).toContain(SwiftTokenKind.DOC_COMMENT)
                expect(kinds).toContain(SwiftTokenKind.DIRECTIVE)
                expect(kinds).toContain(SwiftTokenKind.INTERP_OPEN)
                expect(kinds).toContain(SwiftTokenKind.INTERP_CLOSE)
                expect(kinds).toContain(SwiftTokenKind.MULTILINE_STRING_OPEN)
                expect(kinds).toContain(SwiftTokenKind.MULTILINE_STRING_CLOSE)
                expect(cats).toContain(AstTokenCategory.PREPROCESSOR)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("parses actors, async/throws, protocols, extensions, enums with associated values, and property wrappers") {
            val code = """
                import Foundation

                public protocol Fetchable {
                    associatedtype Item
                    func load() async throws -> Item
                }

                public enum NetworkResult<T> {
                    case success(T)
                    case failure(Error)
                }

                public actor AccountActor: Fetchable {
                    public typealias Item = Int
                    @State private var balance: Int = 0

                    public func load() async throws -> Int {
                        return balance
                    }
                }

                extension AccountActor {
                    func summary() -> String {
                        return "balance=\(balance)"
                    }
                }
            """.trimIndent()
            val doc = SourceDocument("Account.swift", code)
            val res = SwiftAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST))
            expect(res.hasErrors).toBe(false)
            expect(res.syntaxTree).toBeNotNull()

            val struct = SwiftAstLanguagePlugin.extractStructure(res)
            expect(struct.imports.single().specifier).toBe("Foundation")
            val actorSym = struct.outlineSymbols.first { it.name == "AccountActor" }
            expect(actorSym.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(actorSym.selectionRange).toEqual(TextRange.of(actorSym.selectionRange.start, actorSym.selectionRange.end))

            val enumNode = res.program!!.children.filterIsInstance<SwiftAstNode.TypeDecl>().first { it.declKind == "enum" }
            val cases = enumNode.members.filterIsInstance<SwiftAstNode.EnumCaseDecl>()
            expect(cases.map { it.name }).toEqual(listOf("success", "failure"))
        }

        it("recovers from malformed Swift syntax and supports incremental edits") {
            val bad = """
                struct Broken {
                    func oops( {
                        let s = "unclosed
                    }
                }
            """.trimIndent()
            val badRes = SwiftAstLanguagePlugin.parse(SourceDocument("Bad.swift", bad))
            expect(badRes.hasErrors).toBe(true)
            expect(badRes.diagnostics.size).toBeGreaterThan(0)

            val src = """
                struct First { func a() -> Int { return 1 } }
                struct Second { func b() -> Int { return 2 } }
                struct Third { func c() -> Int { return 3 } }
            """.trimIndent()
            val session = SwiftAstLanguagePlugin.createIncrementalSession(SourceDocument("Inc.swift", src))
            val pos = src.indexOf("return 2")
            val edit = AstIncrementalEdit(pos, pos + 8, "return 42")
            val incRes = session.applyEdit(edit)
            val fullRes = SwiftAstLanguagePlugin.parse(SourceDocument("Inc.swift", edit.applyTo(src)))
            expect(incRes.structuralInfo.outlineSymbols).toEqual(fullRes.structuralInfo.outlineSymbols)
        }
    }
}
