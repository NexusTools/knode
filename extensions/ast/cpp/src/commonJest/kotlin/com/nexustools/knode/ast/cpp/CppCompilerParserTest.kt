package com.nexustools.knode.ast.cpp

import com.nexustools.knode.ast.cpp.compiler.CppDecl
import com.nexustools.knode.ast.cpp.compiler.CppExpr
import com.nexustools.knode.ast.cpp.compiler.CppStmt
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val cppCompilerParserSuite: JestSuiteNode = jestSuite("CppCompilerParser") {
    describe("CppCompilerParser") {
        it("parses namespaces, classes, bases, virtual/override methods, and scoped enums") {
            val src = """
                namespace demo {
                    enum class Color : int { Red = 1, Blue = 2 };
                    class Base {
                    public:
                        virtual void run() const noexcept;
                    };
                    class Derived final : public Base {
                    public:
                        void run() const noexcept override {
                            return;
                        }
                    };
                }
            """.trimIndent()
            val unit = CppAstLanguagePlugin.parseCompilerAst(SourceDocument("test.cpp", src))
            expect(unit.declarations.size).toBe(1)
            val ns = unit.declarations[0] as CppDecl.NamespaceDecl
            expect(ns.name).toBe("demo")
            val en = ns.declarations[0] as CppDecl.EnumDecl
            expect(en.isScoped).toBe(true)
            expect(en.constants.size).toBe(2)
            val derived = ns.declarations[2] as CppDecl.ClassDecl
            expect(derived.name).toBe("Derived")
            expect(derived.isFinal).toBe(true)
            expect(derived.bases.size).toBe(1)
            val runFn = derived.members[0] as CppDecl.FunctionDecl
            expect(runFn.isOverride).toBe(true)
            expect(runFn.isConst).toBe(true)
            expect(runFn.isNoexcept).toBe(true)
        }

        it("parses templates, try/catch, range-for, and lambdas") {
            val src = """
                template<typename T>
                int inspect(T items) {
                    try {
                        for (auto x : items) {
                            auto fn = [](int v) { return v; };
                        }
                    } catch (const int& e) {
                        throw e;
                    }
                    return 0;
                }
            """.trimIndent()
            val unit = CppAstLanguagePlugin.parseCompilerAst(SourceDocument("tpl.cpp", src))
            val tpl = unit.declarations[0] as CppDecl.TemplateDecl
            expect(tpl.parameters.size).toBe(1)
            val fn = tpl.declaration as CppDecl.FunctionDecl
            val body = fn.body!!
            val tc = body.statements[0] as CppStmt.TryCatch
            expect(tc.catches.size).toBe(1)
            expect(tc.tryBody.statements[0] is CppStmt.RangeFor).toBe(true)
        }

        it("parses C++ casts, new, and delete expressions") {
            val src = """
                void mem() {
                    auto p = new int(5);
                    static_cast<int>(p);
                    delete p;
                }
            """.trimIndent()
            val unit = CppAstLanguagePlugin.parseCompilerAst(SourceDocument("mem.cpp", src))
            val fn = unit.declarations[0] as CppDecl.FunctionDecl
            val stmts = fn.body!!.statements
            val castStmt = stmts[1] as CppStmt.ExprStmt
            expect(castStmt.expr is CppExpr.CastExpr).toBe(true)
            val delStmt = stmts[2] as CppStmt.ExprStmt
            expect(delStmt.expr is CppExpr.DeleteExpr).toBe(true)
        }

        it("extracts qualified symbols via CppSemanticExtractor") {
            val src = "namespace app { class Engine { public: void start() {} }; }"
            val snap = CppAstLanguagePlugin.semanticExtractor.extract(SourceDocument("eng.cpp", src))
            val qnames = snap.symbols.map { it.qualifiedName }
            expect(qnames).toContain("app")
            expect(qnames).toContain("app::Engine")
            expect(qnames).toContain("app::Engine::start")
        }
    }
}
