package com.nexustools.knode.ast.python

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
val pythonAstPluginSuite: JestSuiteNode = jestSuite("PythonAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers PythonAstLanguagePlugin and resolves extensions and MIME types") {
            AstLanguageRegistry.clear()
            try {
                PythonAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.PYTHON)).toBe(PythonAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("app/main.py")?.id).toBe(AstLanguageId.PYTHON)
                expect(AstLanguageRegistry.findByExtension("pyi")?.id).toBe(AstLanguageId.PYTHON)
                expect(AstLanguageRegistry.findByMimeType("text/x-python")?.id).toBe(AstLanguageId.PYTHON)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 Python 3.13 lexing: INDENT/DEDENT, f-strings, raw/bytes/triple strings") {
        it("emits balanced INDENT and DEDENT tokens and ignores blank/comment lines and brackets") {
            val code = """
                # header comment
                def greet(
                    name: str,
                    count: int = 1
                ):
                    if count > 0:
                        msg = "hi"
                    # mid comment

                    return msg
                x = 42
            """.trimIndent()
            val doc = SourceDocument("indent.py", code)
            val tokens = PythonAstLanguagePlugin.tokenize(doc)
            var indents = 0
            var dedents = 0
            for (i in 0 until tokens.size) {
                if (tokens.kindAt(i) == PythonTokenKind.INDENT) indents++
                if (tokens.kindAt(i) == PythonTokenKind.DEDENT) dedents++
            }
            expect(indents).toBe(2)
            expect(dedents).toBe(2)
        }

        it("tokenizes f-strings with nested {expr!r:.2f}, raw/bytes/triple strings, and escaped braces") {
            val code = """
                s = f"hello {{user}} {user.name!r:.2f} {f'inner {1 + 2}'}"
                r = r"\d+\s+"
                b = br'raw\bytes'
                t = ""${'"'}multi
                line""${'"'}
            """.trimIndent()
            val doc = SourceDocument("strings.py", code)
            val tokens = PythonAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(PythonTokenKind.FSTRING_START)
            expect(kinds).toContain(PythonTokenKind.FSTRING_EXPR_START)
            expect(kinds).toContain(PythonTokenKind.FSTRING_FORMAT_SPEC)
            expect(kinds).toContain(PythonTokenKind.FSTRING_EXPR_END)
            expect(kinds).toContain(PythonTokenKind.FSTRING_END)
            expect(kinds).toContain(PythonTokenKind.STRING_ESCAPE)

            val rawIdx = (0 until tokens.size).first {
                tokens.kindAt(it) == PythonTokenKind.STRING &&
                    (tokens.flagsAt(it) and PythonTokenKind.FLAG_RAW_STRING) != 0
            }
            expect(tokens.sliceAt(rawIdx, doc)).toBe("r\"\\d+\\s+\"")
            val lineRes = PythonAstLanguagePlugin.tokenizeLineRange(doc, 3, 4)
            expect(lineRes.endState.primaryMode).toBe(0)
            expect(lineRes.tokens.size > 0).toBe(true)
        }
    }

    describe("Python 3.13 parsing, PEP 695, match/case, CST, structural info, incremental & recovery") {
        it("parses async def, decorators, PEP 695 type aliases, classes, match/case, and imports") {
            val code = """
                import os as operating_system
                from collections.abc import Sequence, Mapping as Map
                from .local import *

                type Vector[T: float] = list[T]
                __all__ = ["Service", "process"]

                @dataclass
                class Service[T](BaseService):
                    @property
                    def label(self) -> str:
                        return "svc"

                    async def run(self, items: Sequence[T], /, *args: int, flag: bool = True, **kw: str) -> int:
                        match len(items):
                            case 0:
                                return 0
                            case n if n > 0:
                                return n
                        return -1
            """.trimIndent()
            val doc = SourceDocument("service.py", code)
            val result = PythonAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            val tree = result.syntaxTree!!
            expect(tree.rangeAt(0)).toEqual(TextRange.of(0, doc.length))

            val program = result.program!!
            val typeAlias = program.children.filterIsInstance<PythonAstNode.TypeAlias>().first()
            expect(typeAlias.name).toBe("Vector")
            expect(typeAlias.typeParams.first().name).toBe("T")
            expect(typeAlias.typeParams.first().bound).toBe("float")

            val cls = program.children.filterIsInstance<PythonAstNode.ClassDef>().first()
            expect(cls.name).toBe("Service")
            expect(cls.decorators.first().name).toBe("dataclass")
            expect(cls.bases).toEqual(listOf("BaseService"))

            val info = PythonAstLanguagePlugin.extractStructure(result)
            expect(info.imports.size >= 3).toBe(true)
            expect(info.imports.any { it.isWildcard }).toBe(true)
            expect(info.exports.map { it.name }).toEqual(listOf("Service", "process"))
            val clsSym = info.outlineSymbols.first { it.name == "Service" }
            expect(clsSym.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(clsSym.children.any { it.name == "label" && it.kind == AstOutlineSymbolKind.PROPERTY }).toBe(true)
            expect(clsSym.children.any { it.name == "run" && it.kind == AstOutlineSymbolKind.METHOD }).toBe(true)
            expect(info.foldingRanges.isNotEmpty()).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("supports incremental edits and recovers cleanly on malformed input") {
            val doc = SourceDocument("inc.py", "def alpha(x):\n    return x\n")
            val session = PythonAstLanguagePlugin.createIncrementalSession(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val edited = session.applyEdit(AstIncrementalEdit(4, 9, "beta"))
            expect(edited.structuralInfo.outlineSymbols.first().name).toBe("beta")
            expect(edited.syntaxTree).toBeNotNull()

            val broken = SourceDocument(
                "broken.py",
                "def (\n    x = f\"unterminated\n  bad_indent = 1\n@orphan_dec\n"
            )
            val brokenResult = PythonAstLanguagePlugin.parse(
                broken,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(brokenResult.hasErrors).toBe(true)
            expect(brokenResult.syntaxTree).toBeNotNull()
        }
    }
}
