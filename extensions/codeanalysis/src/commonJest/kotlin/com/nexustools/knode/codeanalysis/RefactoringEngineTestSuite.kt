package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val refactoringEngineSuite: JestSuiteNode = jestSuite("RefactoringEngine") {
    beforeAll {
        CodeAnalysisTestBootstrap.ensureRuntimeInstalled()
        AstPluginRegistrationHelper.registerAll24()
        SemanticAnalyzerRegistry.clear()
        SemanticAnalyzerRegistry.registerDefaults()
    }

    afterAll {
        AstLanguageRegistry.clear()
    }

    describe("Universal multi-file refactoring operations and atomic undo") {
        it("performs cross-file renameSymbol with import rewrite and restores exact state on undo") {
            val service = CodeAnalysisService()
            val defUri = "src/domain/Greeter.kt"
            val useUri = "src/app/Runner.kt"

            val origDef = """
                package com.example.domain

                fun formatBadge(name: String): String {
                    return name
                }
            """.trimIndent()
            val origUse = """
                package com.example.app

                import com.example.domain.formatBadge

                fun run(): String {
                    return formatBadge("Admin")
                }
            """.trimIndent()

            service.openDocument(defUri, origDef)
            service.openDocument(useUri, origUse)

            // Reject keyword or collision names
            expect {
                service.refactoring.renameSymbol(defUri, origDef.indexOf("formatBadge") + 2, "class")
            }.toThrow()

            val renameEdit = service.refactoring.renameSymbol(defUri, origDef.indexOf("formatBadge") + 2, "buildBadgeLabel")
            val applyResult = service.refactoring.applyEdit(renameEdit)

            expect(applyResult.modifiedUris).toContain(defUri)
            expect(applyResult.modifiedUris).toContain(useUri)
            expect(service.workspace.snapshot(defUri)!!.text).toContain("fun buildBadgeLabel(")
            expect(service.workspace.snapshot(useUri)!!.text).toContain("import com.example.domain.buildBadgeLabel")
            expect(service.workspace.snapshot(useUri)!!.text).toContain("return buildBadgeLabel(\"Admin\")")

            // Atomic undo restores exact original texts
            service.refactoring.applyEdit(applyResult.undoEdit)
            expect(service.workspace.snapshot(defUri)!!.text).toBe(origDef)
            expect(service.workspace.snapshot(useUri)!!.text).toBe(origUse)
        }

        it("performs extractVariable, extractConstant, extractFunction, and inlineSymbol") {
            val service = CodeAnalysisService()
            val uri = "src/Calc.kt"
            val code = """
                fun calculate(x: Int): Int {
                    val temp = x
                    return temp
                }
            """.trimIndent()
            service.openDocument(uri, code)

            // Extract variable on `x` inside `val temp = x`
            val exprIdx = code.indexOf("= x") + 2
            val varEdit = service.refactoring.extractVariable(uri, TextRange.of(exprIdx, exprIdx + 1), "baseVal")
            service.refactoring.applyEdit(varEdit)
            expect(service.workspace.snapshot(uri)!!.text).toContain("val baseVal = x")

            // Extract constant
            val constText = service.workspace.snapshot(uri)!!.text
            val constTargetIdx = constText.indexOf("baseVal")
            val constEdit = service.refactoring.extractConstant(uri, TextRange.of(constTargetIdx, constTargetIdx + 7), "DEFAULT_BASE")
            service.refactoring.applyEdit(constEdit)
            expect(service.workspace.snapshot(uri)!!.text).toContain("const val DEFAULT_BASE")

            // Extract function on `val temp = ...` line in a clean snippet
            val fnUri = "src/ExtractFn.kt"
            val fnCode = """
                fun process(a: Int, b: Int): Int {
                    val sum = a
                    return sum
                }
            """.trimIndent()
            service.openDocument(fnUri, fnCode)
            val selStart = fnCode.indexOf("a\n")
            val extractFnEdit = service.refactoring.extractFunction(fnUri, TextRange.of(selStart, selStart + 1), "pickA")
            service.refactoring.applyEdit(extractFnEdit)
            val afterExtractFn = service.workspace.snapshot(fnUri)!!.text
            expect(afterExtractFn).toContain("fun pickA(a: Int)")
            expect(afterExtractFn).toContain("pickA(a)")

            // Inline variable
            val inlineUri = "src/Inline.kt"
            val inlineCode = """
                fun demo(): Int {
                    val factor = 42
                    return factor
                }
            """.trimIndent()
            service.openDocument(inlineUri, inlineCode)
            val inlineEdit = service.refactoring.inlineSymbol(inlineUri, inlineCode.indexOf("factor =") + 2)
            service.refactoring.applyEdit(inlineEdit)
            val afterInline = service.workspace.snapshot(inlineUri)!!.text
            expect(afterInline).toContain("return 42")
            expect(afterInline).not.toContain("val factor")
        }

        it("performs multi-file changeSignature, moveSymbol, safeDelete, organizeImports, and generateMembers") {
            val service = CodeAnalysisService()
            val libUri = "src/lib/Greeter.kt"
            val callerUri = "src/app/Caller.kt"

            val libCode = """
                package com.example.lib

                fun welcome(name: String, excited: Boolean): String {
                    return name
                }
            """.trimIndent()
            val callerCode = """
                package com.example.app

                import com.example.lib.welcome

                fun run(): String {
                    return welcome("Bob", true)
                }
            """.trimIndent()

            service.openDocument(libUri, libCode)
            service.openDocument(callerUri, callerCode)

            // changeSignature: reorder params & add new param `prefix`
            val sigEdit = service.refactoring.changeSignature(
                ChangeSignatureRequest(
                    targetUri = libUri,
                    offset = libCode.indexOf("welcome(") + 2,
                    newName = "welcomeUser",
                    newReturnType = "String",
                    parameters = listOf(
                        ParameterChange(name = "prefix", typeText = "String", originalIndex = null, defaultArgumentValue = "\"Hi\""),
                        ParameterChange(name = "isLoud", typeText = "Boolean", originalIndex = 1),
                        ParameterChange(name = "userName", typeText = "String", originalIndex = 0)
                    )
                )
            )
            service.refactoring.applyEdit(sigEdit)

            val updatedLib = service.workspace.snapshot(libUri)!!.text
            val updatedCaller = service.workspace.snapshot(callerUri)!!.text
            expect(updatedLib).toContain("fun welcomeUser(prefix: String, isLoud: Boolean, userName: String): String")
            expect(updatedCaller).toContain("welcomeUser(\"Hi\", true, \"Bob\")")

            // safeDelete blocks when symbol has active usages
            expect {
                service.refactoring.safeDelete(libUri, updatedLib.indexOf("welcomeUser") + 2)
            }.toThrow()

            // moveSymbol moves top-level declaration to another file and updates imports
            val destUri = "src/lib/MovedGreeter.kt"
            service.openDocument(destUri, "package com.example.moved\n")
            val moveEdit = service.refactoring.moveSymbol(libUri, updatedLib.indexOf("welcomeUser") + 2, destUri)
            service.refactoring.applyEdit(moveEdit)
            expect(service.workspace.snapshot(destUri)!!.text).toContain("fun welcomeUser")
            expect(service.workspace.snapshot(libUri)!!.text).not.toContain("fun welcomeUser")

            // organizeImports removes unused & sorts imports
            val orgUri = "src/OrgImports.kt"
            service.openDocument(
                orgUri,
                """
                    import com.z.Zebra
                    import com.a.Alpha
                    import com.unused.DeadImport

                    fun test(x: Zebra, y: Alpha) {
                    }
                """.trimIndent()
            )
            service.refactoring.applyEdit(service.refactoring.organizeImports(orgUri))
            val orgResult = service.workspace.snapshot(orgUri)!!.text
            expect(orgResult).not.toContain("DeadImport")
            expect(orgResult.indexOf("Alpha")).toBeLessThan(orgResult.indexOf("Zebra"))

            // generateMembers creates getters and override stubs
            val genUri = "src/GenMembers.kt"
            val genCode = """
                interface Printable {
                    fun printOut(tag: String): String
                }

                class Report : Printable {
                    var title: String = "Q1"
                }
            """.trimIndent()
            service.openDocument(genUri, genCode)
            val getterEdit = service.refactoring.generateMembers(genUri, genCode.indexOf("class Report") + 7, MemberGenerationKind.GETTER)
            service.refactoring.applyEdit(getterEdit)
            expect(service.workspace.snapshot(genUri)!!.text).toContain("fun getTitle(): String")

            val afterGetter = service.workspace.snapshot(genUri)!!.text
            val overrideEdit = service.refactoring.generateMembers(genUri, afterGetter.indexOf("class Report") + 7, MemberGenerationKind.OVERRIDE_MEMBERS)
            service.refactoring.applyEdit(overrideEdit)
            expect(service.workspace.snapshot(genUri)!!.text).toContain("override fun printOut(tag: String): String")
        }
    }
}
