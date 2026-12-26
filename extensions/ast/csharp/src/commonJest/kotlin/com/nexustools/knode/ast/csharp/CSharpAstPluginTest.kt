package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.model.AstFoldingKind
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
val csharpAstPluginSuite: JestSuiteNode = jestSuite("CSharpAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers CSharpAstLanguagePlugin and resolves .cs/.csx files") {
            AstLanguageRegistry.clear()
            try {
                CSharpAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.CSHARP)).toBe(CSharpAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("src/Program.cs")?.id).toBe(AstLanguageId.CSHARP)
                expect(AstLanguageRegistry.findByExtension("csx")?.id).toBe(CSharpAstLanguagePlugin.id)
                expect(AstLanguageRegistry.findByMimeType("text/x-csharp")?.id).toBe(AstLanguageId.CSHARP)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Layer 0 C# 13 lexing: raw interpolated strings, verbatim strings, preprocessor") {
        it("tokenizes \$\$\"\"\"...{{expr}}...\"\"\", @\"verbatim\", and multi-line raw string line states") {
            val code = buildString {
                append("var raw = $$")
                append("\"\"\"\n")
                append("{literal} {{user.Name}}\n")
                append("\"\"\"")
                append(";\n")
                append("var verb = @\"line1\"\"quote\"\"\";\n")
                append("var interp = $\"val={1 + 2:D4}\";\n")
            }
            val doc = SourceDocument("Strings.cs", code)
            val tokens = CSharpAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(CSharpTokenKind.INTERP_START)
            expect(kinds).toContain(CSharpTokenKind.INTERP_EXPR_START)
            expect(kinds).toContain(CSharpTokenKind.INTERP_EXPR_END)
            expect(kinds).toContain(CSharpTokenKind.INTERP_END)
            expect(kinds).toContain(CSharpTokenKind.INTERP_FORMAT_SPEC)
            expect(kinds).toContain(CSharpTokenKind.RAW_STRING)

            val line0 = CSharpAstLanguagePlugin.tokenizeLineRange(doc, 0, 0)
            expect(line0.endState.primaryMode).toBe(2)
            expect(line0.endState.delimiter).toBe("\"\"\"")
            val line2 = CSharpAstLanguagePlugin.tokenizeLineRange(doc, 1, 2, line0.endState)
            expect(line2.endState.primaryMode).toBe(0)
        }
    }

    describe("C# 13 parsing: file-scoped namespaces, records, primary ctors, properties, LINQ, patterns, CST") {
        it("parses file-scoped namespace, primary constructor, record, properties, LINQ, and #region") {
            val code = """
                #region Imports
                global using System;
                using System.Linq;
                using Dict = System.Collections.Generic.Dictionary<string, int>;
                #endregion

                namespace App.Services;

                public record User(string Name, int Age);

                [Serializable]
                public class UserService<T>(Dict cache) where T : class, allows ref struct {
                    public string Label { get; init; } = "default";
                    public int Count => cache.Count;

                    public async Task<string> FindAsync(int[] nums) {
                        var query = from n in nums where n > 0 orderby n select n * 2;
                        var label = nums switch {
                            [1, .. var rest] => $"rest={rest.Length}",
                            _ => "other"
                        };
                        return await Task.FromResult(label);
                    }
                }

                public enum Mode : byte { Fast = 1, Safe = 2 }
            """.trimIndent()
            val doc = SourceDocument("UserService.cs", code)
            val result = CSharpAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0)).toEqual(TextRange.of(0, doc.length))

            val info = CSharpAstLanguagePlugin.extractStructure(result)
            expect(info.imports.size).toBe(3)
            expect(info.imports.any { it.alias == "Dict" }).toBe(true)

            val nsSym = info.outlineSymbols.first { it.name == "App.Services" }
            expect(nsSym.kind).toBe(AstOutlineSymbolKind.NAMESPACE)
            val svcSym = nsSym.children.first { it.name == "UserService" }
            expect(svcSym.kind).toBe(AstOutlineSymbolKind.CLASS)
            expect(svcSym.children.any { it.name == "Label" && it.kind == AstOutlineSymbolKind.PROPERTY }).toBe(true)
            expect(svcSym.children.any { it.name == "FindAsync" && it.kind == AstOutlineSymbolKind.METHOD }).toBe(true)
            expect(nsSym.children.any { it.name == "Mode" && it.kind == AstOutlineSymbolKind.ENUM }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.REGION }).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("supports incremental updates and recovers cleanly on malformed C# input") {
            val session = CSharpAstLanguagePlugin.createIncrementalSession(
                SourceDocument("Inc.cs", "namespace N { public class Foo { public void Run() {} } }"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val edited = session.applyEdit(AstIncrementalEdit(45, 48, "Exec"))
            val ns = edited.structuralInfo.outlineSymbols.first()
            val cls = ns.children.first()
            expect(cls.children.first().name).toBe("Exec")

            val broken = CSharpAstLanguagePlugin.parse(
                SourceDocument("Err.cs", "namespace Broken { public class { string s = \"unclosed\n"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(broken.hasErrors).toBe(true)
            expect(broken.syntaxTree).toBeNotNull()
        }
    }
}
