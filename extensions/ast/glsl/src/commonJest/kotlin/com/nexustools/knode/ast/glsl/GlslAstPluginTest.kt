package com.nexustools.knode.ast.glsl

import com.nexustools.knode.ast.model.AstIncrementalEdit
import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.model.AstOutlineSymbolKind
import com.nexustools.knode.ast.model.AstParseMode
import com.nexustools.knode.ast.model.AstParseOptions
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val glslAstPluginSuite: JestSuiteNode = jestSuite("GlslAstLanguagePlugin") {
    describe("Registry and Layer 0 GLSL/WGSL lexing") {
        it("registers and resolves all GLSL stage extensions and WGSL") {
            AstLanguageRegistry.clear()
            try {
                GlslAstLanguagePlugin.register()
                expect(AstLanguageRegistry.getById(AstLanguageId.GLSL)?.displayName).toBe("GLSL / WGSL")
                for (ext in listOf("glsl", "vert", "frag", "comp", "geom", "tesc", "tese", "wgsl")) {
                    expect(AstLanguageRegistry.findByExtension(ext)?.id).toBe(AstLanguageId.GLSL)
                }
                expect(AstLanguageRegistry.findByMimeType("text/wgsl")?.id).toBe(AstLanguageId.GLSL)
            } finally {
                AstLanguageRegistry.clear()
            }
        }

        it("tracks nested WGSL block comments and preprocessor line continuations via tokenizeLineRange") {
            val wgsl = "/* outer\n/* inner */\nstill comment */\nfn main() {}"
            val doc = SourceDocument("shader.wgsl", wgsl)
            val l0 = GlslAstLanguagePlugin.tokenizeLineRange(doc, 0, 0, null)
            expect(l0.endState.primaryMode).toBe(GlslLexer.MODE_BLOCK_COMMENT)
            expect(l0.endState.modeStackHash).toBe(1L)
            val l1 = GlslAstLanguagePlugin.tokenizeLineRange(doc, 1, 1, l0.endState)
            expect(l1.endState.primaryMode).toBe(GlslLexer.MODE_BLOCK_COMMENT)
            expect(l1.endState.modeStackHash).toBe(1L)
            val l2 = GlslAstLanguagePlugin.tokenizeLineRange(doc, 2, 2, l1.endState)
            expect(l2.endState.primaryMode).toBe(GlslLexer.MODE_NORMAL)
            expect(l2.endState.modeStackHash).toBe(0L)
        }
    }

    describe("GLSL 4.60 / ES 3.20 and WGSL parsing") {
        it("parses GLSL preprocessor, layout qualifiers, interface blocks, structs, and functions") {
            val glsl = """
                #version 460
                #extension GL_KHR_vulkan_glsl : enable
                #include "lighting.glsl"
                #define MAX_LIGHTS 8

                #ifdef USE_PBR
                layout(set = 0, binding = 0, std140) uniform CameraUBO {
                  mat4 viewProj;
                  vec4 eyePos;
                } camera;
                #endif

                struct Surface {
                  vec3 albedo;
                  float roughness;
                };

                layout(location = 0) in vec3 vNormal;
                layout(location = 0) out vec4 fragColor;
                uniform sampler2D uAlbedoMap;

                vec4 shade(in Surface s, out float lum) {
                  lum = dot(s.albedo, vec3(0.299, 0.587, 0.114));
                  return vec4(s.albedo, 1.0);
                }

                void main() {
                  float l = 0.0;
                  Surface s = Surface(vec3(1.0), 0.5);
                  fragColor = shade(s, l);
                }
            """.trimIndent()

            val doc = SourceDocument("pbr.frag", glsl)
            val result = GlslAstLanguagePlugin.parse(
                doc,
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(result.hasErrors).toBe(false)
            expect(result.syntaxTree).toBeNotNull()

            val structure = GlslAstLanguagePlugin.extractStructure(result)
            expect(structure.imports.any { it.specifier == "lighting.glsl" }).toBe(true)
            expect(structure.exports.any { it.name == "main" }).toBe(true)

            val symbols = structure.outlineSymbols
            expect(symbols.any { it.name == "MAX_LIGHTS" && it.kind == AstOutlineSymbolKind.CONSTANT }).toBe(true)
            val ubo = symbols.first { it.name == "CameraUBO" }
            expect(ubo.kind).toBe(AstOutlineSymbolKind.NAMESPACE)
            expect(ubo.children).toHaveLength(2)
            val surf = symbols.first { it.name == "Surface" }
            expect(surf.kind).toBe(AstOutlineSymbolKind.STRUCT)
            expect(surf.children).toHaveLength(2)
            expect(symbols.any { it.name == "shade" && it.kind == AstOutlineSymbolKind.FUNCTION }).toBe(true)
            expect(symbols.any { it.name == "main" && it.kind == AstOutlineSymbolKind.FUNCTION }).toBe(true)
            expect(structure.foldingRanges.size >= 5).toBe(true)
            expect(structure.bracketPairs.size >= 8).toBe(true)
        }

        it("parses WGSL attributes, structs, var<uniform>, alias, and entry-point functions") {
            val wgsl = """
                enable f16;
                alias Vec4f = vec4<f32>;

                struct Uniforms {
                  mvp: mat4x4<f32>,
                  tint: Vec4f,
                };

                @group(0) @binding(0) var<uniform> uniforms: Uniforms;

                @vertex
                fn vs_main(@location(0) pos: vec3<f32>) -> @builtin(position) vec4<f32> {
                  return uniforms.mvp * vec4<f32>(pos, 1.0);
                }

                @fragment
                fn fs_main() -> @location(0) vec4<f32> {
                  return uniforms.tint;
                }
            """.trimIndent()

            val doc = SourceDocument("quad.wgsl", wgsl)
            val result = GlslAstLanguagePlugin.parse(doc)
            expect(result.hasErrors).toBe(false)

            val structure = result.structuralInfo
            expect(structure.exports.map { it.name }).toEqual(listOf("vs_main", "fs_main"))
            expect(structure.outlineSymbols.any { it.name == "Vec4f" && it.kind == AstOutlineSymbolKind.INTERFACE }).toBe(true)
            val uStruct = structure.outlineSymbols.first { it.name == "Uniforms" }
            expect(uStruct.children).toHaveLength(2)
            val uboVar = structure.outlineSymbols.first { it.name == "uniforms" }
            expect(uboVar.kind).toBe(AstOutlineSymbolKind.VARIABLE)
        }
    }

    describe("Error recovery and incremental edits") {
        it("reports unclosed braces, unclosed comments, and unmatched preprocessor #endif") {
            val broken = """
                #endif
                void main() {
                  vec4 c = vec4(1.0);
                /* unclosed comment
            """.trimIndent()
            val result = GlslAstLanguagePlugin.parse(SourceDocument("broken.glsl", broken))
            expect(result.hasErrors).toBe(true)
            expect(result.diagnostics.any { it.code == "GLSL_UNMATCHED_ENDIF" }).toBe(true)
            expect(result.diagnostics.any { it.code == "GLSL_UNTERMINATED_COMMENT" }).toBe(true)
            expect(result.diagnostics.any { it.code == "GLSL_UNCLOSED_BRACE" }).toBe(true)
        }

        it("updates GLSL symbols and TextRanges across incremental edits") {
            val initial = "struct S { float a; };\nvoid main() {}"
            val session = GlslAstLanguagePlugin.createIncrementalSession(
                SourceDocument("test.vert", initial),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            val off = initial.indexOf("float a")
            val updated = session.applyEdit(AstIncrementalEdit(off, off + 7, "vec4 color"))
            val fresh = GlslAstLanguagePlugin.parse(
                SourceDocument("test.vert", "struct S { vec4 color; };\nvoid main() {}"),
                AstParseOptions(mode = AstParseMode.LOSSLESS_CST_AND_AST)
            )
            expect(updated.hasErrors).toBe(false)
            val uMain = updated.structuralInfo.outlineSymbols[1]
            val fMain = fresh.structuralInfo.outlineSymbols[1]
            expect(uMain.range.packed).toBe(fMain.range.packed)
            expect(uMain.selectionRange).toEqual(fMain.selectionRange)
        }
    }
}
