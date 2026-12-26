package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val crossFileNavigationSuite: JestSuiteNode = jestSuite("CrossFileNavigation") {
    beforeAll {
        CodeAnalysisTestBootstrap.ensureRuntimeInstalled()
        AstPluginRegistrationHelper.registerAll24()
        SemanticAnalyzerRegistry.clear()
        SemanticAnalyzerRegistry.registerDefaults()
    }

    afterAll {
        AstLanguageRegistry.clear()
    }

    describe("Multi-file Ctrl+Click navigation, hierarchies, signature help, inlay hints, and semantic tokens") {
        it("resolves cross-module Kotlin definitions, implementations, type hierarchy, call hierarchy, and inlay hints") {
            val service = CodeAnalysisService()

            val baseUri = "src/core/Renderer.kt"
            val baseCode = """
                package com.example.core

                /** Base contract for UI renderers. */
                interface Renderer {
                    fun render(title: String, count: Int): String
                }
            """.trimIndent()

            val implUri = "src/desktop/DesktopRenderer.kt"
            val implCode = """
                package com.example.desktop

                import com.example.core.Renderer

                class DesktopRenderer : Renderer {
                    val label = "Desktop"

                    override fun render(title: String, count: Int): String {
                        return label
                    }
                }
            """.trimIndent()

            val appUri = "src/app/Main.kt"
            val appCode = """
                package com.example.app

                import com.example.desktop.DesktopRenderer

                fun launchApp() {
                    val renderer: DesktopRenderer = DesktopRenderer()
                    val output = renderer.render("Home", 2)
                }
            """.trimIndent()

            service.openDocument(baseUri, baseCode)
            service.openDocument(implUri, implCode)
            service.openDocument(appUri, appCode)

            // Ctrl+Click on `DesktopRenderer` import or instantiation jumps to DesktopRenderer.kt
            val importTypeOffset = appCode.indexOf("DesktopRenderer") + 2
            val importDefs = service.definitionAt(appUri, importTypeOffset)
            expect(importDefs.size).toBeGreaterThan(0)
            expect(importDefs.first().uri).toBe(implUri)

            // Ctrl+Click on `renderer.render(...)` jumps to DesktopRenderer.render
            val callRenderOffset = appCode.indexOf("render(\"Home\"") + 2
            val renderDefs = service.definitionAt(appUri, callRenderOffset)
            expect(renderDefs.size).toBeGreaterThan(0)
            expect(renderDefs.first().uri).toBe(implUri)

            // typeDefinitionAt on `renderer` variable jumps to class DesktopRenderer
            val varRendererOffset = appCode.indexOf("renderer.render") + 2
            val typeDefs = service.typeDefinitionAt(appUri, varRendererOffset)
            expect(typeDefs.size).toBeGreaterThan(0)
            expect(typeDefs.first().uri).toBe(implUri)

            // implementationsAt on `interface Renderer` finds `DesktopRenderer`
            val rendererDeclOffset = baseCode.indexOf("Renderer {") + 2
            val impls = service.implementationsAt(baseUri, rendererDeclOffset)
            expect(impls.map { it.uri }).toContain(implUri)

            // typeHierarchy on DesktopRenderer shows parent Renderer
            val implClassOffset = implCode.indexOf("DesktopRenderer :") + 2
            val hierarchy = service.typeHierarchy(implUri, implClassOffset)
            expect(hierarchy).toBeNotNull()
            expect(hierarchy!!.parents.map { it.symbol.name }).toContain("Renderer")

            // callHierarchy on DesktopRenderer.render shows incoming call from launchApp
            val implRenderOffset = implCode.indexOf("fun render") + 5
            val callHier = service.callHierarchy(implUri, implRenderOffset)
            expect(callHier).toBeNotNull()
            expect(callHier!!.incomingCalls.map { it.from.symbol.name }).toContain("launchApp")

            // signatureHelpAt inside `renderer.render("Home", 2)` highlights active parameter 1 (`count`)
            val sigOffset = appCode.indexOf("2)") + 1
            val sigHelp = service.signatureHelpAt(appUri, sigOffset)
            expect(sigHelp).toBeNotNull()
            expect(sigHelp!!.activeParameter).toBe(1)
            expect(sigHelp.signatures.first().parameters.map { it.label }).toContain("title: String")

            // completionsAt after `renderer.` suggests `render` and `label`
            val afterDotOffset = appCode.indexOf("renderer.render") + "renderer.".length
            val memberCompletions = service.completionsAt(appUri, afterDotOffset)
            expect(memberCompletions.map { it.label }).toContain("render")
            expect(memberCompletions.map { it.label }).toContain("label")

            // inlayHints on appUri include inferred type for `output` and parameter names
            val hints = service.inlayHints(appUri)
            expect(hints.any { it.kind == InlayHintKind.PARAMETER && it.label.contains("title") }).toBe(true)

            // semanticTokens & workspaceSymbols
            expect(service.semanticTokens(appUri).size).toBeGreaterThan(0)
            expect(service.workspaceSymbols("Renderer").map { it.name }).toContain("DesktopRenderer")
        }

        it("resolves cross-file TypeScript, PHP, C++, and Python imports and member usages") {
            val service = CodeAnalysisService()

            // TypeScript multi-file
            val tsModelUri = "web/models.ts"
            val tsServiceUri = "web/service.ts"
            service.openDocument(
                tsModelUri,
                """
                    export class UserAccount {
                        readonly id: number;
                        displayName: string;
                        getSummary(): string {
                            return this.displayName;
                        }
                    }
                """.trimIndent()
            )
            val tsServiceCode = """
                import { UserAccount } from "./models";

                export function printUser(account: UserAccount): string {
                    return account.getSummary();
                }
            """.trimIndent()
            service.openDocument(tsServiceUri, tsServiceCode)

            val tsDef = service.definitionAt(tsServiceUri, tsServiceCode.indexOf("getSummary()") + 2)
            expect(tsDef.size).toBeGreaterThan(0)
            expect(tsDef.first().uri).toBe(tsModelUri)

            // PHP multi-file
            val phpRepoUri = "php/UserRepo.php"
            val phpCtrlUri = "php/UserController.php"
            service.openDocument(
                phpRepoUri,
                """
                    <?php
                    namespace App\Repo;
                    class UserRepo {
                        public function findById(int ${'$'}id): string {
                            return "user";
                        }
                    }
                """.trimIndent()
            )
            val phpCtrlCode = """
                <?php
                namespace App\Http;
                use App\Repo\UserRepo;
                function handleRequest(UserRepo ${'$'}repo): string {
                    return ${'$'}repo->findById(42);
                }
            """.trimIndent()
            service.openDocument(phpCtrlUri, phpCtrlCode)
            val phpDef = service.definitionAt(phpCtrlUri, phpCtrlCode.indexOf("findById(42)") + 2)
            expect(phpDef.size).toBeGreaterThan(0)
            expect(phpDef.first().uri).toBe(phpRepoUri)

            // C++ multi-file
            val cppHdrUri = "native/math_ops.hpp"
            val cppSrcUri = "native/main.cpp"
            service.openDocument(
                cppHdrUri,
                """
                    int computeFast(int v) {
                        return v;
                    }
                """.trimIndent()
            )
            val cppMainCode = """
                #include "math_ops.hpp"
                int main() {
                    return computeFast(9);
                }
            """.trimIndent()
            service.openDocument(cppSrcUri, cppMainCode)
            val cppDef = service.definitionAt(cppSrcUri, cppMainCode.indexOf("computeFast(9)") + 2)
            expect(cppDef.size).toBeGreaterThan(0)
            expect(cppDef.first().uri).toBe(cppHdrUri)

            // Python multi-file
            val pyModUri = "py/helpers.py"
            val pyMainUri = "py/runner.py"
            service.openDocument(
                pyModUri,
                """
                    def normalize_name(raw: str) -> str:
                        return raw
                """.trimIndent()
            )
            val pyMainCode = """
                from helpers import normalize_name

                def run() -> str:
                    return normalize_name("knode")
            """.trimIndent()
            service.openDocument(pyMainUri, pyMainCode)
            val pyDef = service.definitionAt(pyMainUri, pyMainCode.indexOf("normalize_name(\"knode\")") + 2)
            expect(pyDef.size).toBeGreaterThan(0)
            expect(pyDef.first().uri).toBe(pyModUri)
        }
    }
}
