package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val semanticLintAndFeedbackSuite: JestSuiteNode = jestSuite("SemanticLintAndAgentFeedback") {
    beforeAll {
        CodeAnalysisTestBootstrap.ensureRuntimeInstalled()
        AstPluginRegistrationHelper.registerAll24()
        SemanticAnalyzerRegistry.clear()
        SemanticAnalyzerRegistry.registerDefaults()
    }

    afterAll {
        AstLanguageRegistry.clear()
    }

    describe("Deep semantic linting, Damerau-Levenshtein QuickFixes, and EditDiagnosticTracker") {
        it("detects type mismatches, arity mismatches, parameter type mismatches, mutability violations, unknown members, and undeclared symbols with QuickFixes") {
            val service = CodeAnalysisService()
            val uri = "src/LintSample.kt"
            val code = """
                import com.example.UnusedImport

                class Account(val balance: Int) {
                    fun deposit(amount: Int): Int {
                        return amount
                    }
                }

                fun runChecks() {
                    val counter: Int = "wrong"
                    counter = 10
                    val unusedLocal = 123
                    val acct: Account = Account(100)
                    val badMember = acct.balanc
                    val badArity = acct.deposit(1, 2)
                    val badArgType = acct.deposit("fifty")
                    val typoVar = contr
                }

                fun brokenReturn(): Int {
                    return "not-an-int"
                }
            """.trimIndent()

            service.openDocument(uri, code)
            val diags = service.diagnosticsFor(uri)
            val codes = diags.map { it.code }

            expect(codes).toContain(LintCode.UNUSED_IMPORT)
            expect(codes).toContain(LintCode.TYPE_MISMATCH)
            expect(codes).toContain(LintCode.MUTABILITY_VIOLATION)
            expect(codes).toContain(LintCode.UNUSED_LOCAL)
            expect(codes).toContain(LintCode.UNKNOWN_MEMBER)
            expect(codes).toContain(LintCode.ARITY_MISMATCH)
            expect(codes).toContain(LintCode.PARAMETER_TYPE_MISMATCH)
            expect(codes).toContain(LintCode.UNDECLARED_SYMBOL)

            // Unknown member `balanc` suggests `balance` via Damerau-Levenshtein
            val unknownMemberDiag = diags.first { it.code == LintCode.UNKNOWN_MEMBER }
            expect(unknownMemberDiag.message).toContain("Did you mean 'balance'?")
            expect(unknownMemberDiag.quickFixes.size).toBeGreaterThan(0)
            expect(unknownMemberDiag.quickFixes.first().title).toContain("balance")

            // Undeclared variable `contr` suggests `counter` (Damerau-Levenshtein distance 2)
            val undeclaredDiag = diags.first { it.code == LintCode.UNDECLARED_SYMBOL && it.message.contains("contr") }
            expect(undeclaredDiag.message).toContain("Did you mean 'counter'?")
            val fix = undeclaredDiag.quickFixes.first()
            service.refactoring.applyQuickFix(fix)

            val updatedText = service.workspace.snapshot(uri)!!.text
            expect(updatedText).toContain("val typoVar = counter")
            val postDiags = service.diagnosticsFor(uri)
            expect(postDiags.none { it.code == LintCode.UNDECLARED_SYMBOL && it.message.contains("contr") }).toBe(true)
        }

        it("detects unresolved relative imports and duplicate declarations") {
            val service = CodeAnalysisService()
            val uri = "src/DupAndImport.ts"
            val code = """
                import { MissingThing } from "./nonexistent_file";

                const dupValue: number = 1;
                const dupValue: number = 2;

                function consume(): number {
                    return dupValue;
                }
            """.trimIndent()

            service.openDocument(uri, code)
            val diags = service.diagnosticsFor(uri)
            expect(diags.map { it.code }).toContain(LintCode.UNRESOLVED_IMPORT)
            expect(diags.map { it.code }).toContain(LintCode.DUPLICATE_DECLARATION)
        }

        it("detects broken reverse-dependent callers in EditDiagnosticDiff and formats agent feedback") {
            val service = CodeAnalysisService()
            val apiUri = "src/api/MathApi.kt"
            val callerUri = "src/app/Caller.kt"

            service.openDocument(
                apiUri,
                """
                    package com.example.api

                    fun computePrice(base: Int): Int {
                        return base
                    }
                """.trimIndent()
            )
            service.openDocument(
                callerUri,
                """
                    package com.example.app

                    import com.example.api.computePrice

                    fun checkout(): Int {
                        return computePrice(50)
                    }
                """.trimIndent()
            )

            // Initially zero errors across workspace
            expect(service.diagnosticsFor(callerUri).filter { it.severity == LintSeverity.ERROR }.size).toBe(0)
            expect(service.index.dependentUrisOf(apiUri)).toContain(callerUri)

            // Now agent edits MathApi.kt to require a second mandatory parameter `tax: Int`
            val diff = service.editTracker.applyEditsAndDiff(
                mapOf(
                    apiUri to """
                        package com.example.api

                        fun computePrice(base: Int, tax: Int): Int {
                            return base
                        }
                    """.trimIndent()
                )
            )

            expect(diff.editedUris).toContain(apiUri)
            expect(diff.affectedUris).toContain(callerUri)
            expect(diff.hasNewErrors).toBe(true)
            expect(diff.introduced.any { it.uri == callerUri && it.code == LintCode.ARITY_MISMATCH }).toBe(true)

            val feedback = diff.formatForAgentFeedback()
            expect(feedback).toContain("Post-Edit Diagnostic Feedback")
            expect(feedback).toContain(callerUri)
            expect(feedback).toContain(LintCode.ARITY_MISMATCH)
        }

        it("ingests external compiler diagnostics and merges without duplicates") {
            val service = CodeAnalysisService()
            val uri = "src/Main.kt"
            service.openDocument(
                uri,
                """
                    fun main() {
                        val x = 1
                    }
                """.trimIndent()
            )
            val ingested = service.externalDiagnostics.ingestToolOutput(
                "kotlinc",
                """
                    e: $uri:2:9: Unresolved reference: externalMissing
                    src/Other.ts(4,2): error TS2304: Cannot find name 'foo'.
                """.trimIndent()
            )
            expect(ingested.size).toBe(2)

            val merged = service.diagnosticsFor(uri)
            expect(merged.any { it.source == "kotlinc" && it.message.contains("externalMissing") }).toBe(true)

            // Re-ingesting identical line does not duplicate
            service.externalDiagnostics.ingestToolOutput("kotlinc", "e: $uri:2:9: Unresolved reference: externalMissing")
            val mergedAgain = service.diagnosticsFor(uri)
            expect(mergedAgain.count { it.message.contains("externalMissing") }).toBe(1)
        }
    }
}
