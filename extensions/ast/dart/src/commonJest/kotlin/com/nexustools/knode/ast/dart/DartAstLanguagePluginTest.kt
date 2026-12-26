package com.nexustools.knode.ast.dart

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
val dartAstSuite: JestSuiteNode = jestSuite("DartAstLanguagePlugin") {
    describe("Registration and metadata") {
        it("registers Dart plugin and resolves by id, extension, and mime type") {
            AstLanguageRegistry.clear()
            try {
                DartAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.DART)).toBe(DartAstLanguagePlugin)
                expect(AstLanguageRegistry.findByPath("lib/src/app.dart")).toBe(DartAstLanguagePlugin)
                expect(AstLanguageRegistry.findByMimeType("text/x-dart")).toBe(DartAstLanguagePlugin)
                expect(DartAstLanguagePlugin.dialectIds.contains("dart3.7")).toBe(true)
            } finally {
                AstLanguageRegistry.clear()
            }
        }
    }

    describe("Dart 3.7 lexing, nested comments, triple quotes, and string interpolation") {
        it("tokenizes string interpolation, triple quotes, raw strings, and digit separators") {
            val src = """
                final count = 1_000_000;
                final msg = 'Hello ${'$'}name, next=${'$'}{count + 1}!';
                final multi = '''line1
                line2''';
                final raw = r'no \n escape';
            """.trimIndent()
            val doc = SourceDocument("interp.dart", src)
            val tokens = DartAstLanguagePlugin.tokenize(doc)
            val kinds = (0 until tokens.size).map { tokens.kindAt(it) }

            expect(kinds).toContain(DartTokenKind.NUMBER_LITERAL)
            expect(kinds).toContain(DartTokenKind.INTERP_START)
            expect(kinds).toContain(DartTokenKind.INTERP_END)
            expect(kinds).toContain(DartTokenKind.STRING_PART)
            expect(kinds).toContain(DartTokenKind.STRING_LITERAL)
        }

        it("tracks nested block comments and triple-quoted strings across tokenizeLineRange") {
            val src = """
                /* outer /* inner */
                still outer */
                const s = ""${'"'}first
                second""${'"'};
            """.trimIndent()
            val doc = SourceDocument("nested.dart", src)

            val l0 = DartAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(DartLexer.MODE_BLOCK_COMMENT)
            expect(l0.endState.modeStackHash).toBe(1L)

            val l1 = DartAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.endState.primaryMode).toBe(DartLexer.MODE_NORMAL)

            val l2 = DartAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l1.endState)
            expect(l2.endState.primaryMode).toBe(DartLexer.MODE_TRIPLE_DOUBLE)

            val l3 = DartAstLanguagePlugin.tokenizeLineRange(doc, 3, 3, l2.endState)
            expect(l3.endState.primaryMode).toBe(DartLexer.MODE_NORMAL)
        }
    }

    describe("Dart 3.7 parsing, CST, structure extraction, error recovery, and incremental edits") {
        it("parses null safety, sealed classes, mixins, extensions, extension types, async*/sync*, cascades, and metadata") {
            val src = """
                import 'dart:async' deferred as asyncLib show Stream;
                export 'src/api.dart' hide InternalHelper;

                sealed class Result<T> {
                  const Result();
                }

                mixin Loggable on Object {
                  void log(String msg) => emitLog(msg);
                }

                extension StringX on String? {
                  String orEmpty() => this ?? '';
                }

                extension type const UserId(int value) implements Object {
                  bool get isValid => value > 0;
                }

                enum Status {
                  ready(1),
                  busy(2);
                  final int code;
                  const Status(this.code);
                }

                class Service with Loggable {
                  late final String label;
                  final int? port;

                  Service({required this.label, this.port});

                  @override
                  String toString() => label!;

                  Stream<int> ticks(int max) async* {
                    for (var i = 0; i < max; i++) {
                      yield i;
                    }
                  }

                  Iterable<int> syncRange(int n) sync* {
                    yield* [n];
                  }

                  void configure(List<int> items) {
                    items
                      ..add(1)
                      ..add(2);
                  }
                }
            """.trimIndent()
            val doc = SourceDocument("service.dart", src)
            val result = DartAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )

            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()
            expect(result.syntaxTree!!.rangeAt(0).packed).toBe(TextRange.of(0, src.length).packed)

            val children = result.program!!.children
            val imp = children.filterIsInstance<DartAstNode.ImportDirective>().single()
            expect(imp.uri).toBe("dart:async")
            expect(imp.isDeferred).toBe(true)
            expect(imp.alias).toBe("asyncLib")
            expect(imp.showNames).toEqual(listOf("Stream"))

            val cls = children.filterIsInstance<DartAstNode.ClassDecl>().first { it.name == "Result" }
            expect(cls.modifiers.contains("sealed")).toBe(true)

            val extType = children.filterIsInstance<DartAstNode.ExtensionTypeDecl>().single()
            expect(extType.name).toBe("UserId")
            expect(extType.isConst).toBe(true)
            expect(extType.representationField).toBe("value")

            val service = children.filterIsInstance<DartAstNode.ClassDecl>().first { it.name == "Service" }
            val methods = service.members.filterIsInstance<DartAstNode.FunctionDecl>()
            expect(methods.first { it.name == "ticks" }.generatorKind).toBe("async*")
            expect(methods.first { it.name == "syncRange" }.generatorKind).toBe("sync*")
            expect(methods.first { it.name == "toString" }.metadata.single().name).toBe("override")

            val info = result.structuralInfo
            expect(info.imports).toHaveLength(1)
            expect(info.exports.map { it.name }).toContain("Result")
            expect(info.exports.map { it.name }).toContain("UserId")
            expect(info.outlineSymbols.any { it.kind == AstOutlineSymbolKind.TRAIT && it.name == "Loggable" }).toBe(true)
            expect(info.outlineSymbols.any { it.kind == AstOutlineSymbolKind.ENUM && it.name == "Status" }).toBe(true)
            expect(info.foldingRanges.any { it.kind == AstFoldingKind.CLASS }).toBe(true)
            expect(info.bracketPairs.isNotEmpty()).toBe(true)
        }

        it("recovers from syntax errors and matches full parse on incremental edits") {
            val bad = """
                class Broken {
                  void bad( { }
                  int ok() => 42;
                }
            """.trimIndent()
            val badRes = DartAstLanguagePlugin.parse(SourceDocument("bad.dart", bad))
            expect(badRes.hasErrors).toBe(true)

            val initial = """
                class Counter {
                  int value = 0;
                  int inc() => value + 1;
                }
            """.trimIndent()
            val session = DartAstLanguagePlugin.createIncrementalSession(
                SourceDocument("counter.dart", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val idx = initial.indexOf("value + 1")
            val updated = session.applyEdit(AstIncrementalEdit(idx, idx + 9, "value + 10"))
            val full = DartAstLanguagePlugin.parse(
                SourceDocument("counter.dart", updated.document.text),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            expect(updated.tokens!!.size).toBe(full.tokens!!.size)
            expect(updated.structuralInfo.outlineSymbols).toEqual(full.structuralInfo.outlineSymbols)
        }
    }
}
