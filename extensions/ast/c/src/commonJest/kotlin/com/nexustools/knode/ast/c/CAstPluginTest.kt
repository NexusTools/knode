package com.nexustools.knode.ast.c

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
val cAstPluginSuite: JestSuiteNode = jestSuite("CAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers CAstLanguagePlugin and resolves .c/.h files") {
            AstLanguageRegistry.clear()
            try {
                CAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.C)).toBe(CAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("src/kernel.c")?.id).toBe(AstLanguageId.C)
                expect(AstLanguageRegistry.findByExtension("h")?.id).toBe(AstLanguageId.C)
                expect(AstLanguageRegistry.findByMimeType("text/x-csrc")?.id).toBe(AstLanguageId.C)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 C23 lexing: preprocessor, multiline macros, digraphs, C23 literals") {
        it("tokenizes multiline #define, #include, digraphs, binary literals, and digit separators") {
            val code = """
                #include <stdio.h>
                #include "local.h"
                #define MAX(a, b) \
                    ((a) > (b) ? (a) : (b))
                #ifdef DEBUG
                int arr<:2:> = <% 0b1010'0101, 0x1.8p2 %>;
                #endif
            """.trimIndent()
            val doc = SourceDocument("digraph.c", code)
            val tokens = CAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(CTokenKind.PREPROCESSOR_DIRECTIVE)
            expect(kinds).toContain(CTokenKind.PREPROCESSOR_HEADER)
            expect(kinds).toContain(CTokenKind.NUMBER)
            expect(kinds.any { it == CTokenKind.LBRACKET }).toBe(true)
            expect(kinds.any { it == CTokenKind.LBRACE }).toBe(true)

            val digraphBrackets = (0 until tokens.size).count {
                (tokens.flagsAt(it) and CTokenKind.FLAG_DIGRAPH) != 0
            }
            expect(digraphBrackets).toBe(4)

            val lineRes = CAstLanguagePlugin.tokenizeLineRange(doc, 2, 2)
            expect(lineRes.endState.primaryMode).toBe(2)
        }
    }

    describe("C23 parsing: structs, unions, enums, typedefs, function pointers, variadics, CST & recovery") {
        it("parses full C23 declarations, extracts outline/imports/folding, and builds CST") {
            val code = """
                #include <stdarg.h>
                #include "config.h"

                #if defined(__STDC__)
                #define API_VERSION 23
                #endif

                typedef int (*Callback)(int code, const char* msg);

                struct Point {
                    double x;
                    double y;
                    unsigned int flags : 4;
                };

                union Value {
                    int i;
                    float f;
                };

                enum Status : unsigned char {
                    STATUS_OK = 0,
                    STATUS_ERR = 1
                };

                [[nodiscard]] int log_printf(const char* fmt, ...) {
                    return 0;
                }
            """.trimIndent()
            val doc = SourceDocument("module.c", code)
            val result = CAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0)).toEqual(TextRange.of(0, doc.length))

            val program = result.program!!
            val fn = program.children.filterIsInstance<CAstNode.FunctionDecl>().first()
            expect(fn.name).toBe("log_printf")
            expect(fn.isVariadic).toBe(true)
            expect(fn.attributes).toEqual(listOf("[[nodiscard]]"))

            val td = program.children.filterIsInstance<CAstNode.TypedefDecl>().first()
            expect(td.aliasName).toBe("Callback")
            expect(td.isFunctionPointer).toBe(true)

            val info = CAstLanguagePlugin.extractStructure(result)
            expect(info.imports.map { it.specifier }).toEqual(listOf("stdarg.h", "config.h"))
            expect(info.outlineSymbols.any { it.name == "Point" && it.kind == AstOutlineSymbolKind.STRUCT }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "Value" && it.kind == AstOutlineSymbolKind.STRUCT }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "Status" && it.kind == AstOutlineSymbolKind.ENUM }).toBe(true)
            expect(info.outlineSymbols.any { it.name == "API_VERSION" && it.kind == AstOutlineSymbolKind.CONSTANT }).toBe(true)
            expect(info.foldingRanges.isNotEmpty()).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("supports incremental edits and recovers from malformed C input") {
            val session = CAstLanguagePlugin.createIncrementalSession(
                SourceDocument("inc.c", "int foo(void) { return 1; }"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val edited = session.applyEdit(AstIncrementalEdit(4, 7, "bar"))
            expect(edited.structuralInfo.outlineSymbols.first().name).toBe("bar")

            val broken = CAstLanguagePlugin.parse(
                SourceDocument("err.c", "/* unclosed comment\nint x = \"unterminated;\nvoid f(int a { }"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(broken.hasErrors).toBe(true)
            expect(broken.syntaxTree).toBeNotNull()
        }
    }
}
