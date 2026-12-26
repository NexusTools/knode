package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
import com.nexustools.knode.ast.javascript.compiler.JsExpr
import com.nexustools.knode.ast.javascript.compiler.JsStmt
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val tsCompilerParserSuite: JestSuiteNode = jestSuite("TsCompilerParser") {
    describe("TypeScript compiler AST parsing") {
        it("parses interfaces, type aliases, enums, namespaces, and module declarations") {
            val code = """
                export interface User<T> extends Base {
                    id: number;
                    name: T;
                }
                export type Result<T> = { ok: true; value: T } | { ok: false };
                export const enum Color {
                    Red = 1,
                    Green = 2,
                    Blue = 3
                }
                namespace Util {
                    export function id(x: number): number { return x; }
                }
                declare module "virtual-mod" {
                    export const flag: boolean;
                }
                import req = require("fs");
                export = req;
            """.trimIndent()
            val doc = SourceDocument("types.ts", code)
            val program = TypeScriptAstLanguagePlugin.parseCompilerAst(doc, AstParseOptions())
            expect(program.statements.size).toBe(7)
            val iface = (program.statements[0] as JsStmt.ExportDecl).declaration as JsStmt.InterfaceDecl
            expect(iface.name).toBe("User")
            val alias = (program.statements[1] as JsStmt.ExportDecl).declaration as JsStmt.TypeAliasDecl
            expect(alias.name).toBe("Result")
            val enumDecl = (program.statements[2] as JsStmt.ExportDecl).declaration as JsStmt.EnumDecl
            expect(enumDecl.name).toBe("Color")
            expect(enumDecl.isConst).toBe(true)
            expect(enumDecl.members.size).toBe(3)
            val ns = program.statements[3] as JsStmt.NamespaceDecl
            expect(ns.name).toBe("Util")
            val modDecl = (program.statements[4] as JsStmt.DeclareStmt).declaration as JsStmt.NamespaceDecl
            expect(modDecl.isStringModule).toBe(true)
            expect(modDecl.name).toBe("virtual-mod")
            val impReq = program.statements[5] as JsStmt.ImportDecl
            expect(impReq.isRequireAlias).toBe(true)
            expect(impReq.source).toBe("fs")
            val expEq = program.statements[6] as JsStmt.ExportDecl
            expect(expEq.isExportEquals).toBe(true)
        }

        it("parses .d.ts ambient declarations and class modifiers") {
            val code = """
                declare function greet(name: string): void;
                declare abstract class Service {
                    public readonly id: string;
                    protected override run(): Promise<void>;
                }
            """.trimIndent()
            val doc = SourceDocument("ambient.d.ts", code)
            val program = TypeScriptAstLanguagePlugin.parseCompilerAst(
                doc,
                AstParseOptions(dialectFlags = JavaScriptTokenKind.DIALECT_DTS)
            )
            expect(program.statements.size).toBe(2)
            expect(program.statements[0] is JsStmt.DeclareStmt).toBe(true)
            val cls = (program.statements[1] as JsStmt.DeclareStmt).declaration as JsStmt.ClassDecl
            expect(cls.isAbstract).toBe(true)
            expect(cls.isDeclare).toBe(true)
            expect(cls.members.size).toBe(2)
        }

        it("parses TSX and TS expression assertions") {
            val doc = SourceDocument("comp.tsx", "const x = (foo as string); const y = bar satisfies Record<string, number>; const v = <Button label=\"ok\" />;")
            val program = TypeScriptAstLanguagePlugin.parseCompilerAst(
                doc,
                AstParseOptions(dialectFlags = JavaScriptTokenKind.DIALECT_JSX)
            )
            expect(program.statements.size).toBe(3)
            expect((program.statements[0] as JsStmt.VariableDecl).declarations[0].init is JsExpr.AsExpr).toBe(true)
            expect((program.statements[1] as JsStmt.VariableDecl).declarations[0].init is JsExpr.SatisfiesExpr).toBe(true)
            expect((program.statements[2] as JsStmt.VariableDecl).declarations[0].init is JsExpr.JsxElement).toBe(true)
        }

        it("supports parseCompilerAstFromTokens") {
            val doc = SourceDocument("tok.ts", "type Id = string;")
            val tokens = TypeScriptAstLanguagePlugin.tokenize(doc, AstParseOptions())
            val program = TypeScriptAstLanguagePlugin.parseCompilerAstFromTokens(doc, tokens, AstParseOptions())
            expect(program.statements.size).toBe(1)
            expect(program.statements[0] is JsStmt.TypeAliasDecl).toBe(true)
        }
    }
}
