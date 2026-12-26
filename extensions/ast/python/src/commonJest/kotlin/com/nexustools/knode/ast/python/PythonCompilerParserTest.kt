package com.nexustools.knode.ast.python

import com.nexustools.knode.ast.python.compiler.PyExpr
import com.nexustools.knode.ast.python.compiler.PyPattern
import com.nexustools.knode.ast.python.compiler.PyStmt
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val pythonCompilerParserSuite: JestSuiteNode = jestSuite("PyCompilerParser & PythonSemanticExtractor") {
    describe("Statements and declarations") {
        it("parses decorated classes, async/sync functions, type annotations, and PEP 695 type aliases") {
            val code = """
                type Matrix[T] = list[list[T]]

                @dataclass
                class Point(BasePoint):
                    x: int = 0
                    y: int = 0

                    @staticmethod
                    def origin() -> Point:
                        return Point(0, 0)

                    async def fetch(self, url: str) -> bytes:
                        data = await client.get(url)
                        return data
            """.trimIndent()
            val program = PythonAstLanguagePlugin.parseCompilerAst(SourceDocument("types.py", code))
            expect(program.diagnostics.size).toBe(0)
            expect(program.body.size).toBe(2)

            val alias = program.body[0] as PyStmt.TypeAlias
            expect(alias.name).toBe("Matrix")
            expect(alias.typeParams.size).toBe(1)
            expect(alias.typeParams[0].name).toBe("T")

            val cls = program.body[1] as PyStmt.ClassDef
            expect(cls.name).toBe("Point")
            expect(cls.decorators.size).toBe(1)
            expect(cls.bases.size).toBe(1)
            expect(cls.body.size).toBe(4)

            val fieldX = cls.body[0] as PyStmt.AnnAssign
            expect((fieldX.target as PyExpr.Name).id).toBe("x")
            expect(fieldX.value != null).toBe(true)

            val origin = cls.body[2] as PyStmt.FuncDef
            expect(origin.name).toBe("origin")
            expect(origin.decorators.size).toBe(1)
            expect((origin.returns as PyExpr.Name).id).toBe("Point")

            val fetch = cls.body[3] as PyStmt.AsyncFuncDef
            expect(fetch.name).toBe("fetch")
            expect(fetch.params.size).toBe(2)
            expect((fetch.params[1].annotation as PyExpr.Name).id).toBe("str")
        }

        it("parses control flow, try/except*/else/finally, with, and imports") {
            val code = """
                import os, sys as system
                from pathlib import Path, PurePath as PP

                if a and b:
                    x = 1
                elif c or not d:
                    x = 2
                else:
                    x = 3

                for item in items:
                    continue
                else:
                    pass

                try:
                    with open("f.txt") as fh:
                        content = fh.read()
                except* ValueError as eg:
                    raise RuntimeError("bad") from eg
                finally:
                    done = True
            """.trimIndent()
            val program = PythonAstLanguagePlugin.parseCompilerAst(SourceDocument("flow.py", code))
            expect(program.diagnostics.map { "${it.code}: ${it.message}" }).toEqual(emptyList<String>())
            expect(program.body[0] is PyStmt.Import).toBe(true)
            expect(program.body[1] is PyStmt.ImportFrom).toBe(true)
            expect(program.body[2] is PyStmt.If).toBe(true)
            expect(program.body[3] is PyStmt.For).toBe(true)

            val tryStmt = program.body[4] as PyStmt.Try
            expect(tryStmt.handlers.size).toBe(1)
            expect(tryStmt.handlers[0].isStar).toBe(true)
            expect(tryStmt.handlers[0].name).toBe("eg")
            expect(tryStmt.finalBody.size).toBe(1)
        }

        it("parses structural match/case statements and patterns") {
            val code = """
                match value:
                    case 0 | 1 as n:
                        result = n
                    case [head, *tail] if head > 0:
                        result = tail
                    case _:
                        result = None
            """.trimIndent()
            val program = PythonAstLanguagePlugin.parseCompilerAst(SourceDocument("match.py", code))
            expect(program.diagnostics.size).toBe(0)
            val matchStmt = program.body[0] as PyStmt.Match
            expect(matchStmt.cases.size).toBe(3)
            expect(matchStmt.cases[0].pattern is PyPattern.MatchAs).toBe(true)
            val seq = matchStmt.cases[1].pattern as PyPattern.MatchSequence
            expect(seq.patterns.size).toBe(2)
            expect(seq.patterns[1] is PyPattern.MatchStar).toBe(true)
            expect(matchStmt.cases[1].guard != null).toBe(true)
            expect(matchStmt.cases[2].pattern is PyPattern.MatchAs).toBe(true)
        }
    }

    describe("Expressions") {
        it("respects operator precedence and parses comprehensions, lambdas, and f-strings") {
            val code = """
                arith = 1 + 2 * 3 ** 2
                comp = [x * x for x in nums if x > 0]
                dcomp = {k: v for k, v in pairs}
                fn = lambda a, b=1: a + b
                msg = f"hello {name}"
                sub = arr[1:10:2]
            """.trimIndent()
            val program = PythonAstLanguagePlugin.parseCompilerAst(SourceDocument("exprs.py", code))
            expect(program.diagnostics.map { "${it.code}: ${it.message}" }).toEqual(emptyList<String>())

            val arith = (program.body[0] as PyStmt.Assign).value as PyExpr.BinOp
            expect(arith.op).toBe("+")
            val mul = arith.right as PyExpr.BinOp
            expect(mul.op).toBe("*")
            expect((mul.right as PyExpr.BinOp).op).toBe("**")

            expect((program.body[1] as PyStmt.Assign).value is PyExpr.ListComp).toBe(true)
            expect((program.body[2] as PyStmt.Assign).value is PyExpr.DictComp).toBe(true)
            expect((program.body[3] as PyStmt.Assign).value is PyExpr.Lambda).toBe(true)
            expect((program.body[4] as PyStmt.Assign).value is PyExpr.JoinedStr).toBe(true)
            val sub = (program.body[5] as PyStmt.Assign).value as PyExpr.Subscript
            expect(sub.slice is PyExpr.Slice).toBe(true)
        }
    }

    describe("PythonSemanticExtractor") {
        it("extracts symbols, parameters, type annotations, and references") {
            val code = """
                class Greeter:
                    prefix: str = "Hello"

                    def greet(self, name: str) -> str:
                        return f"{self.prefix} {name}"

                g = Greeter()
                out = g.greet("World")
            """.trimIndent()
            val doc = SourceDocument("greeter.py", code)
            expect(PythonAstLanguagePlugin.semanticExtractor).toBe(PythonSemanticExtractor)
            val snapshot = PythonAstLanguagePlugin.semanticExtractor.extract(doc)
            expect(snapshot.diagnostics.size).toBe(0)

            val classSym = snapshot.symbols.first { it.name == "Greeter" }
            expect(classSym.kind).toBe("class")

            val fieldSym = snapshot.symbols.first { it.name == "prefix" }
            expect(fieldSym.kind).toBe("field")
            expect(fieldSym.typeText).toBe("str")
            expect(fieldSym.containerQualifiedName).toBe("Greeter")

            val methodSym = snapshot.symbols.first { it.name == "greet" }
            expect(methodSym.kind).toBe("method")
            expect(methodSym.returnType).toBe("str")
            expect(methodSym.parameterNames).toEqual(listOf("self", "name"))
            expect(methodSym.parameterTypes).toEqual(listOf(null, "str"))

            val calls = snapshot.references.filter { it.kind == "call" }
            expect(calls.any { it.name == "Greeter" }).toBe(true)
            expect(calls.any { it.name == "greet" && it.qualifier == "g" && it.argumentCount == 1 }).toBe(true)
        }
    }
}
