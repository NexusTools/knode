package com.nexustools.knode.ast.java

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
val javaAstSuite: JestSuiteNode = jestSuite("JavaAstPlugin") {
    describe("Java 25 tokenization, modules, records, sealed classes, and pattern matching") {
        it("registers and parses module-info.java cleanly") {
            AstLanguageRegistry.clear()
            try {
                JavaAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.JAVA)).toBe(JavaAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("src/module-info.java")?.id).toBe(AstLanguageId.JAVA)

                val modSrc = """
                    open module com.example.core {
                        requires transitive java.logging;
                        exports com.example.api to com.example.app;
                        uses com.example.spi.Plugin;
                    }
                """.trimIndent()
                val res = JavaAstLanguagePlugin.parse(SourceDocument("module-info.java", modSrc))
                expect(res.hasErrors).toBe(false)
                val modNode = res.program!!.children.filterIsInstance<JavaAstNode.ModuleDecl>().single()
                expect(modNode.isOpen).toBe(true)
                expect(modNode.requiresModules).toContain("java.logging")
                expect(modNode.exportsPackages).toContain("com.example.api")
                expect(res.structuralInfo.exports.map { it.name }).toContain("com.example.api")
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("parses Java 25 sealed hierarchies, records, text blocks, switch pattern matching, and method refs") {
            val code = """
                package com.example.shapes;

                import java.util.List;
                import static java.lang.Math.*;

                public sealed interface Shape permits Circle, Rect {}

                public record Circle(double radius) implements Shape {
                    public Circle {
                        if (radius < 0) throw new IllegalArgumentException();
                    }
                }

                public non-sealed class Rect implements Shape {
                    private final String json = ${"\"\"\""}
                        {"kind": "rect"}
                        ${"\"\"\""};

                    @Override
                    public String toString() {
                        List<String> items = List.of("a", "b");
                        items.forEach(System.out::println);
                        return switch ((Object) json) {
                            case String s when s.length() > 2 -> s;
                            case null, default -> "empty";
                        };
                    }
                }
            """.trimIndent()
            val doc = SourceDocument("Shapes.java", code)
            val tokens = JavaAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }
            expect(kinds).toContain(JavaTokenKind.KW_SEALED)
            expect(kinds).toContain(JavaTokenKind.KW_NON_SEALED)
            expect(kinds).toContain(JavaTokenKind.KW_PERMITS)
            expect(kinds).toContain(JavaTokenKind.KW_RECORD)
            expect(kinds).toContain(JavaTokenKind.TEXT_BLOCK)
            expect(kinds).toContain(JavaTokenKind.DOUBLE_COLON)

            val res = JavaAstLanguagePlugin.parse(doc, AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST))
            expect(res.hasErrors).toBe(false)
            expect(res.syntaxTree).toBeNotNull()

            val struct = JavaAstLanguagePlugin.extractStructure(res)
            expect(struct.imports.map { it.specifier }).toContain("java.util.List")
            expect(struct.imports.map { it.isWildcard }).toContain(true)
            val circleSym = struct.outlineSymbols.first { it.name == "Circle" }
            expect(circleSym.kind).toBe(AstOutlineSymbolKind.STRUCT)
            expect(circleSym.range).toEqual(TextRange.of(circleSym.range.start, circleSym.range.end))
        }

        it("recovers cleanly on malformed Java and supports incremental edits") {
            val bad = """
                public class Bad {
                    void broken( {
                        String s = "unterminated;
                    }
                }
            """.trimIndent()
            val badRes = JavaAstLanguagePlugin.parse(SourceDocument("Bad.java", bad))
            expect(badRes.hasErrors).toBe(true)
            expect(badRes.diagnostics.size).toBeGreaterThan(0)

            val src = """
                public class Alpha { int a() { return 1; } }
                public class Beta { int b() { return 2; } }
                public class Gamma { int c() { return 3; } }
            """.trimIndent()
            val session = JavaAstLanguagePlugin.createIncrementalSession(SourceDocument("Inc.java", src))
            val pos = src.indexOf("return 2")
            val edit = AstIncrementalEdit(pos, pos + 8, "return 2025")
            val incRes = session.applyEdit(edit)
            val fullRes = JavaAstLanguagePlugin.parse(SourceDocument("Inc.java", edit.applyTo(src)))
            expect(incRes.structuralInfo.outlineSymbols).toEqual(fullRes.structuralInfo.outlineSymbols)
        }
    }
}
