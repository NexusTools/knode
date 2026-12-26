package com.nexustools.knode.ast.c

import com.nexustools.knode.ast.c.compiler.CDecl
import com.nexustools.knode.ast.c.compiler.CExpr
import com.nexustools.knode.ast.c.compiler.CPreprocessor
import com.nexustools.knode.ast.c.compiler.CPreprocessorConfig
import com.nexustools.knode.ast.c.compiler.CStmt
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val cCompilerParserSuite: JestSuiteNode = jestSuite("CCompilerParser") {
    describe("CPreprocessor") {
        it("expands object and function-like macros and handles undef") {
            val pp = CPreprocessor(CPreprocessorConfig(initialDefines = mapOf("BASE" to "10")))
            val src = """
                #define ADD(a, b) ((a) + (b))
                int x = ADD(BASE, 5);
                #undef BASE
                #ifdef BASE
                int bad = 1;
                #else
                int good = 2;
                #endif
            """.trimIndent()
            val out = pp.process(src, "main.c")
            expect(out.contains("((10) + (5))")).toBe(true)
            expect(out.contains("int good = 2;")).toBe(true)
            expect(out.contains("int bad = 1;")).toBe(false)
        }

        it("resolves virtual includes with pragma once and rejects cycles") {
            val headers = mapOf(
                "a.h" to "#pragma once\nint a_val = 1;\n",
                "cycle1.h" to "#include \"cycle2.h\"\n",
                "cycle2.h" to "#include \"cycle1.h\"\n"
            )
            val pp = CPreprocessor(CPreprocessorConfig(includeResolver = { name, _ -> headers[name] }))
            val out = pp.process("#include \"a.h\"\n#include \"a.h\"\n", "main.c")
            expect(out.split("int a_val = 1;").size - 1).toBe(1)

            val cyclePp = CPreprocessor(CPreprocessorConfig(includeResolver = { name, _ -> headers[name] }))
            cyclePp.process("#include \"cycle1.h\"\n", "main.c")
            expect(cyclePp.getDiagnostics().any { it.message.contains("Circular") }).toBe(true)
        }
    }

    describe("CCompilerParser") {
        it("parses function, variable, typedef, and static_assert declarations") {
            val src = """
                typedef int MyInt;
                static_assert(1 == 1, "ok");
                static int counter = 0;
                int add(int a, int b) {
                    if (a > b) {
                        return a + b;
                    }
                    return b;
                }
            """.trimIndent()
            val unit = CAstLanguagePlugin.parseCompilerAst(SourceDocument("test.c", src))
            expect(unit.declarations.size).toBe(4)
            expect(unit.declarations[0] is CDecl.TypedefDecl).toBe(true)
            expect(unit.declarations[1] is CDecl.StaticAssertDecl).toBe(true)
            val fn = unit.declarations[3] as CDecl.FunctionDecl
            expect(fn.name).toBe("add")
            expect(fn.params.size).toBe(2)
            val body = fn.body!!
            expect(body.statements[0] is CStmt.If).toBe(true)
            val ret = body.statements[1] as CStmt.Return
            expect(ret.value is CExpr.Identifier).toBe(true)
        }

        it("extracts semantic symbols and references via CSemanticExtractor") {
            val src = "int helper(int x) { return x; }\nint main(void) { return helper(42); }"
            val snap = CAstLanguagePlugin.semanticExtractor.extract(SourceDocument("sem.c", src))
            expect(snap.symbols.map { it.name }).toContain("helper")
            expect(snap.symbols.map { it.name }).toContain("main")
            expect(snap.references.any { it.name == "helper" && it.kind == "call" }).toBe(true)
        }
    }
}
