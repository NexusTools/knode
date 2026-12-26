package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.compiler.JsStmt
import com.nexustools.knode.ast.javascript.compiler.JsTypeNode
import com.nexustools.knode.ast.javascript.compiler.JsTypeParser
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val typeScriptTypeAstTestSuite: JestSuiteNode = jestSuite("TypeScriptTypeAstTest") {
    describe("JsTypeParser") {
        it("parses primitive and builtin typed-array types") {
            for (name in listOf("i32", "i64", "f32", "f64", "number", "boolean", "string", "void", "bigint", "any", "unknown", "never", "null", "undefined", "Uint8Array", "Float32Array", "Float64Array", "ArenaView")) {
                val node = JsTypeParser.parse(name)
                expect(node is JsTypeNode.Primitive).toBe(true)
                expect((node as JsTypeNode.Primitive).name).toBe(name)
            }
        }

        it("parses generic, array, tuple, union, intersection, and nullable types") {
            val generic = JsTypeParser.parse("Map<string, i32>") as JsTypeNode.Generic
            expect((generic.base as JsTypeNode.TypeRef).name).toBe("Map")
            expect(generic.typeArguments.size).toBe(2)

            val arr = JsTypeParser.parse("f64[]") as JsTypeNode.Array
            expect((arr.elementType as JsTypeNode.Primitive).name).toBe("f64")

            val tuple = JsTypeParser.parse("[number, string]") as JsTypeNode.Tuple
            expect(tuple.elements.size).toBe(2)

            val union = JsTypeParser.parse("string | number | boolean") as JsTypeNode.Union
            expect(union.types.size).toBe(3)

            val inter = JsTypeParser.parse("Foo & Bar") as JsTypeNode.Intersection
            expect(inter.types.size).toBe(2)

            val nullablePipe = JsTypeParser.parse("string | null") as JsTypeNode.Nullable
            expect((nullablePipe.inner as JsTypeNode.Primitive).name).toBe("string")

            val nullableOpt = JsTypeParser.parse("i32?") as JsTypeNode.Nullable
            expect((nullableOpt.inner as JsTypeNode.Primitive).name).toBe("i32")
        }

        it("parses function, object literal, literal, indexed access, conditional, keyof, and typeof types") {
            val fn = JsTypeParser.parse("(a: i32, b: f64) => boolean") as JsTypeNode.Function
            expect(fn.parameters.size).toBe(2)
            expect(fn.parameters[0].name).toBe("a")
            expect((fn.returnType as JsTypeNode.Primitive).name).toBe("boolean")

            val obj = JsTypeParser.parse("{ x: number; y?: string }") as JsTypeNode.ObjectLiteral
            expect(obj.members.size).toBe(2)
            expect(obj.members[0].name).toBe("x")
            expect(obj.members[1].optional).toBe(true)

            val lit = JsTypeParser.parse("\"ok\"") as JsTypeNode.Literal
            expect(lit.valueKind).toBe("string")

            val idx = JsTypeParser.parse("User[\"name\"]") as JsTypeNode.IndexedAccess
            expect((idx.objectType as JsTypeNode.TypeRef).name).toBe("User")

            val cond = JsTypeParser.parse("T extends string ? i32 : f64") as JsTypeNode.Conditional
            expect((cond.trueType as JsTypeNode.Primitive).name).toBe("i32")

            val ko = JsTypeParser.parse("keyof Point") as JsTypeNode.KeyOf
            expect((ko.operand as JsTypeNode.TypeRef).name).toBe("Point")

            val to = JsTypeParser.parse("typeof defaultConfig") as JsTypeNode.TypeOf
            expect(to.operand).toBe("defaultConfig")
        }
    }

    describe("JsTypeAnnotation.typeNode") {
        it("populates structured typeNode from TypeScript parser") {
            val program = TypeScriptAstLanguagePlugin.parseCompilerAst(
                "function add(a: i32, b: f64): Float64Array { return new Float64Array(1); }"
            )
            val fn = program.statements.first() as JsStmt.FunctionDecl
            expect(fn.params[0].typeAnnotation?.typeNode is JsTypeNode.Primitive).toBe(true)
            expect((fn.params[0].typeAnnotation?.typeNode as JsTypeNode.Primitive).name).toBe("i32")
            expect((fn.returnType?.typeNode as JsTypeNode.Primitive).name).toBe("Float64Array")
        }
    }

    describe("TypeScriptSemanticExtractor") {
        it("extracts symbols and references from TypeScript source") {
            val doc = SourceDocument(
                "sample.ts",
                """
                interface Greeter { greet(): string; }
                type Name = string;
                enum Mode { Fast, Slow }
                class Person implements Greeter {
                    name: string = "a";
                    greet(): string {
                        return helper(this.name);
                    }
                }
                function helper(v: Name): string { return v; }
                const p: Person = new Person();
                """.trimIndent()
            )
            val snapshot = TypeScriptAstLanguagePlugin.semanticExtractor.extract(doc)
            val namesByKind = snapshot.symbols.groupBy({ it.kind }, { it.name })
            expect(namesByKind["interface"].orEmpty().contains("Greeter")).toBe(true)
            expect(namesByKind["type_alias"].orEmpty().contains("Name")).toBe(true)
            expect(namesByKind["enum"].orEmpty().contains("Mode")).toBe(true)
            expect(namesByKind["class"].orEmpty().contains("Person")).toBe(true)
            expect(namesByKind["field"].orEmpty().contains("name")).toBe(true)
            expect(namesByKind["method"].orEmpty().contains("greet")).toBe(true)
            expect(namesByKind["function"].orEmpty().contains("helper")).toBe(true)
            expect(namesByKind["parameter"].orEmpty().contains("v")).toBe(true)
            expect(namesByKind["variable"].orEmpty().contains("p")).toBe(true)
            expect(snapshot.references.any { it.kind == "call" && it.name == "helper" }).toBe(true)
        }
    }
}
