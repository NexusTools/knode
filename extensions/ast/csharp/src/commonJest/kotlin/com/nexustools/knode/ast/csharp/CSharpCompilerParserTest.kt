package com.nexustools.knode.ast.csharp

import com.nexustools.knode.ast.csharp.compiler.CsDecl
import com.nexustools.knode.ast.csharp.compiler.CsExpr
import com.nexustools.knode.ast.csharp.compiler.CsStmt
import com.nexustools.knode.ast.csharp.compiler.CsTypeRef
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val csharpCompilerParserSuite: JestSuiteNode = jestSuite("CsCompilerParser") {
    describe("Declarations and namespaces") {
        it("parses usings, file-scoped namespace, records, primary constructors, generics, and constraints") {
            val code = """
                global using System;
                using static System.Math;
                using Dict = System.Collections.Generic.Dictionary<string, int>;

                namespace App.Services;

                public record User(string Name, int Age);

                public record struct Point(int X, int Y);

                /// <summary>Service type.</summary>
                [Serializable]
                public class UserService<T>(Dict cache) : BaseService, IService where T : class {
                    private readonly int _limit = 10;
                    public string Label { get; init; } = "default";
                    public int Count => cache.Count;
                    public event Action? Changed;

                    public UserService(Dict cache, int limit) : this(cache) {
                        _limit = limit;
                    }

                    public async Task<string> FindAsync(int[] nums, string? fallback = null) {
                        return await Task.FromResult(fallback ?? "none");
                    }
                }

                public enum Mode : byte { Fast = 1, Safe = 2 }
                public delegate int Adder(int a, int b);
            """.trimIndent()

            val unit = CSharpAstLanguagePlugin.parseCompilerAst(SourceDocument("UserService.cs", code))
            expect(unit.diagnostics.isEmpty()).toBe(true)
            expect(unit.usings.size).toBe(3)
            expect(unit.usings[0].isGlobal).toBe(true)
            expect(unit.usings[1].isStatic).toBe(true)
            expect(unit.usings[2].alias).toBe("Dict")

            val ns = unit.members.filterIsInstance<CsDecl.NamespaceDecl>().single()
            expect(ns.isFileScoped).toBe(true)
            expect(ns.name).toBe("App.Services")

            val user = ns.members.filterIsInstance<CsDecl.TypeDecl>().first { it.name == "User" }
            expect(user.kind).toBe(CsDecl.TypeKind.RECORD)
            expect(user.primaryConstructorParams.size).toBe(2)

            val point = ns.members.filterIsInstance<CsDecl.TypeDecl>().first { it.name == "Point" }
            expect(point.kind).toBe(CsDecl.TypeKind.RECORD_STRUCT)

            val svc = ns.members.filterIsInstance<CsDecl.TypeDecl>().first { it.name == "UserService" }
            expect(svc.kind).toBe(CsDecl.TypeKind.CLASS)
            expect(svc.attributes.size).toBe(1)
            expect(svc.typeParameters.single().name).toBe("T")
            expect(svc.baseTypes.size).toBe(2)
            expect(svc.docComment).toBeNotNull()
            expect(svc.members.filterIsInstance<CsDecl.FieldDecl>().size).toBe(1)
            expect(svc.members.filterIsInstance<CsDecl.PropertyDecl>().size).toBe(2)
            expect(svc.members.filterIsInstance<CsDecl.EventDecl>().size).toBe(1)
            expect(svc.members.filterIsInstance<CsDecl.ConstructorDecl>().size).toBe(1)
            expect(svc.members.filterIsInstance<CsDecl.MethodDecl>().size).toBe(1)

            val mode = ns.members.filterIsInstance<CsDecl.EnumDecl>().single()
            expect(mode.name).toBe("Mode")
            expect((mode.underlyingType as CsTypeRef.Predefined).name).toBe("byte")
            expect(mode.members.size).toBe(2)

            val del = ns.members.filterIsInstance<CsDecl.DelegateDecl>().single()
            expect(del.name).toBe("Adder")
            expect(del.parameters.size).toBe(2)
        }
    }

    describe("Statements and Pratt expressions") {
        it("parses control flow, switch expressions, lambdas, null-conditional, ranges, casts, and interpolated strings") {
            val code = """
                namespace Demo {
                    public class Runner {
                        public int Run(int[] items, object? obj) {
                            var total = 0;
                            if (obj is string s) {
                                total += s.Length;
                            }
                            foreach (var x in items) {
                                total += x;
                            }
                            for (int i = 0; i < 3; i++) {
                                total += i;
                            }
                            while (total < 10) { total++; }
                            do { total--; } while (total > 20);
                            try {
                                var label = items.Length switch {
                                    0 => "empty",
                                    _ => $"count={items.Length}"
                                };
                                var t = typeof(string);
                                var n = nameof(items);
                                var d = default(int);
                                var c = (int)3.14;
                                var r = items[1..^1];
                                var f = (int a, int b) => a + b;
                                var y = obj?.ToString() ?? "fallback";
                                return total + c + d + f(1, 2) + label.Length + n.Length + r.Length + y.Length + (t == null ? 0 : 1);
                            } catch (Exception ex) when (ex != null) {
                                return -1;
                            } finally {
                                total = 0;
                            }
                        }

                        public IEnumerable<int> Gen() {
                            yield return 1;
                            yield break;
                        }
                    }
                }
            """.trimIndent()

            val unit = CSharpAstLanguagePlugin.parseCompilerAst(SourceDocument("Runner.cs", code))
            expect(unit.diagnostics.isEmpty()).toBe(true)

            val ns = unit.members.filterIsInstance<CsDecl.NamespaceDecl>().single()
            val cls = ns.members.filterIsInstance<CsDecl.TypeDecl>().single()
            val run = cls.members.filterIsInstance<CsDecl.MethodDecl>().first { it.name == "Run" }
            val body = run.body!!
            expect(body.statements.any { it is CsStmt.If }).toBe(true)
            expect(body.statements.any { it is CsStmt.ForEach }).toBe(true)
            expect(body.statements.any { it is CsStmt.For }).toBe(true)
            expect(body.statements.any { it is CsStmt.While }).toBe(true)
            expect(body.statements.any { it is CsStmt.DoWhile }).toBe(true)
            val tryStmt = body.statements.filterIsInstance<CsStmt.TryCatchFinally>().single()
            expect(tryStmt.catches.size).toBe(1)
            expect(tryStmt.catches.single().filter).toBeNotNull()
            expect(tryStmt.finallyBlock).toBeNotNull()

            val gen = cls.members.filterIsInstance<CsDecl.MethodDecl>().first { it.name == "Gen" }
            val genStmts = gen.body!!.statements
            expect(genStmts[0] is CsStmt.YieldReturn).toBe(true)
            expect(genStmts[1] is CsStmt.YieldBreak).toBe(true)

            val labelDecl = tryStmt.tryBlock.statements.first() as CsStmt.LocalVarDecl
            expect(labelDecl.declarators.single().initializer is CsExpr.SwitchExpr).toBe(true)
        }
    }

    describe("Semantic extraction") {
        it("extracts symbols and references via CSharpAstLanguagePlugin.semanticExtractor") {
            val code = """
                namespace Acme;
                public class Widget {
                    public string Title { get; set; } = "";
                    public void Render() {
                        Helper(Title);
                    }
                    private void Helper(string s) {}
                }
            """.trimIndent()
            val snapshot = CSharpAstLanguagePlugin.semanticExtractor.extract(SourceDocument("Widget.cs", code))
            expect(snapshot.symbols.any { it.qualifiedName == "Acme" && it.kind == "namespace" }).toBe(true)
            expect(snapshot.symbols.any { it.qualifiedName == "Acme.Widget" && it.kind == "class" }).toBe(true)
            expect(snapshot.symbols.any { it.qualifiedName == "Acme.Widget.Title" && it.kind == "property" && it.isMutable }).toBe(true)
            expect(snapshot.symbols.any { it.qualifiedName == "Acme.Widget.Render" && it.kind == "method" }).toBe(true)
            expect(snapshot.symbols.any { it.qualifiedName == "Acme.Widget.Helper" && it.visibility == "private" }).toBe(true)
            expect(snapshot.references.any { it.name == "Helper" && it.kind == "call" }).toBe(true)
        }
    }
}
