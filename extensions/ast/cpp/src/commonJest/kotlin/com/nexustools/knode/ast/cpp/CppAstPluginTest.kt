package com.nexustools.knode.ast.cpp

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
val cppAstPluginSuite: JestSuiteNode = jestSuite("CppAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers CppAstLanguagePlugin and resolves C++ extensions and MIME types") {
            AstLanguageRegistry.clear()
            try {
                CppAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.CPP)).toBe(CppAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("engine/core.cpp")?.id).toBe(AstLanguageId.CPP)
                expect(AstLanguageRegistry.findByExtension("cppm")?.id).toBe(AstLanguageId.CPP)
                expect(AstLanguageRegistry.findByMimeType("text/x-c++src")?.id).toBe(AstLanguageId.CPP)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 C++23 lexing: raw strings, spaceship, scopes, attributes, line states") {
        it("tokenizes raw strings R\"delim(...)delim\" across lines and tracks AstLineLexState") {
            val code = """
                auto text = R"raw(hello
                (world)
                )raw";
                auto cmp = (a <=> b);
            """.trimIndent()
            val doc = SourceDocument("raw.cpp", code)
            val tokens = CppAstLanguagePlugin.tokenize(doc)
            val rawIdx = (0 until tokens.size).first { tokens.kindAt(it) == CppTokenKind.RAW_STRING }
            expect(tokens.sliceAt(rawIdx, doc)).toContain("hello\n(world)")
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(CppTokenKind.SPACESHIP)

            val line0 = CppAstLanguagePlugin.tokenizeLineRange(doc, 0, 0)
            expect(line0.endState.primaryMode).toBe(3)
            expect(line0.endState.delimiter).toBe("raw")
            val line2 = CppAstLanguagePlugin.tokenizeLineRange(doc, 1, 2, line0.endState)
            expect(line2.endState.primaryMode).toBe(0)
            expect(line2.endState.delimiter).toBeNull()
        }
    }

    describe("C++23 parsing: modules, concepts, namespaces, templates, classes, operators, lambdas, CST") {
        it("parses C++23 modules, concepts, namespaces, classes, ctors/dtors, operator overloads, and lambdas") {
            val code = """
                export module math.vec;
                import <vector>;
                import "base.hpp";

                namespace math::inline v2 {
                    template<typename T>
                    concept Addable = requires(T a, T b) {
                        a + b;
                    };

                    template<typename T>
                    class Vec2 {
                    public:
                        Vec2(T x, T y) : x_(x), y_(y) {}
                        ~Vec2() noexcept = default;

                        [[nodiscard]] Vec2 operator+(const Vec2& other) const {
                            auto fn = [this]<typename U>(U scale) noexcept -> U { return scale; };
                            return Vec2(x_ + other.x_, y_ + other.y_);
                        }
                    private:
                        T x_;
                        T y_;
                    };

                    [[nodiscard]] bool lessThan(int a, int b) {
                        return a < b;
                    }
                }
            """.trimIndent()
            val doc = SourceDocument("vec.cppm", code)
            val result = CppAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0)).toEqual(TextRange.of(0, doc.length))

            val info = CppAstLanguagePlugin.extractStructure(result)
            expect(info.imports.map { it.specifier }).toEqual(listOf("vector", "base.hpp"))
            expect(info.exports.any { it.name == "math.vec" }).toBe(true)

            val nsSym = info.outlineSymbols.first { it.name == "math::inline v2" }
            expect(nsSym.kind).toBe(AstOutlineSymbolKind.NAMESPACE)
            expect(nsSym.children.any { it.name == "Addable" && it.kind == AstOutlineSymbolKind.INTERFACE }).toBe(true)
            val vecSym = nsSym.children.first { it.name == "Vec2" }
            expect(vecSym.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(vecSym.children.any { it.name == "Vec2" && it.kind == AstOutlineSymbolKind.CONSTRUCTOR }).toBe(true)
            expect(vecSym.children.any { it.name == "~Vec2" && it.kind == AstOutlineSymbolKind.CONSTRUCTOR }).toBe(true)
            expect(vecSym.children.any { it.name == "operator+" && it.kind == AstOutlineSymbolKind.METHOD }).toBe(true)
            expect(nsSym.children.any { it.name == "lessThan" && it.kind == AstOutlineSymbolKind.FUNCTION }).toBe(true)
            expect(info.foldingRanges.isNotEmpty()).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("supports incremental sessions and malformed input recovery") {
            val session = CppAstLanguagePlugin.createIncrementalSession(
                SourceDocument("inc.cpp", "namespace app { int run() { return 0; } }"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val edited = session.applyEdit(AstIncrementalEdit(20, 23, "exec"))
            val ns = edited.structuralInfo.outlineSymbols.first()
            expect(ns.children.first().name).toBe("exec")

            val broken = CppAstLanguagePlugin.parse(
                SourceDocument("err.cpp", "template<typename T class Bad { R\"x(unterminated"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(broken.hasErrors).toBe(true)
            expect(broken.syntaxTree).toBeNotNull()
        }
    }
}
