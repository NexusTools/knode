package com.nexustools.knode.idea

import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeProjectTemplateType
import com.nexustools.knode.idea.model.KNodeTargetBackend
import com.nexustools.knode.idea.service.KNodePluginActions
import com.nexustools.knode.idea.service.KNodeProjectManagerService
import com.nexustools.knode.idea.ui.KNodeExtensionCheckboxPanel
import com.nexustools.knode.idea.ui.KNodeTargetCheckboxPanel
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.File
import java.nio.file.Files

@JestSuite
val kNodeIdeaUiAndServiceSuite = jestSuite("KNodeIdeaUiAndService") {
    describe("KNodeTargetCheckboxPanel and KNodeExtensionCheckboxPanel") {
        it("updates target selections cleanly and notifies change callbacks") {
            val panel = KNodeTargetCheckboxPanel(setOf(KNodeTargetBackend.JVM))
            var latest = panel.selectedTargets()
            panel.setOnSelectionChanged { latest = it }

            panel.setSelectedTargets(KNodeTargetBackend.mobileDefaults())
            expect(panel.selectedTargets()).toEqual(KNodeTargetBackend.mobileDefaults())
            expect(latest).toEqual(KNodeTargetBackend.mobileDefaults())
            expect(panel.checkboxFor(KNodeTargetBackend.ANDROID)?.isSelected).toBe(true)
            expect(panel.checkboxFor(KNodeTargetBackend.JVM)?.isSelected).toBe(false)
        }

        it("locks required extensions with disabled checkboxes and requirement tooltips") {
            val panel = KNodeExtensionCheckboxPanel(initialSelection = emptySet())
            panel.setLockedRequiredExtensions(
                mapOf(KNodeExtensionModule.WEBSOCKETS to setOf("knode.modules.webSocket", "genericui.webview"))
            )

            val wsCheckbox = panel.checkboxFor(KNodeExtensionModule.WEBSOCKETS)
            expect(wsCheckbox).toBeNotNull()
            expect(wsCheckbox?.isSelected).toBe(true)
            expect(wsCheckbox?.isEnabled).toBe(false)
            expect(wsCheckbox?.toolTipText ?: "").toContain("Required by:")
            expect(wsCheckbox?.toolTipText ?: "").toContain("genericui.webview")
            expect(panel.selectedExtensions()).toContain(KNodeExtensionModule.WEBSOCKETS)
        }
    }

    describe("KNodeProjectManagerService and KNodePluginActions") {
        it("scaffolds, inspects, and updates a KNode project on disk") {
            val tempDir = Files.createTempDirectory("knode-idea-test-").toFile()
            try {
                val actions = KNodePluginActions(KNodeProjectManagerService())
                val config = KNodeProjectConfig(
                    projectName = "DemoKNodeService",
                    appId = "com.example.demoknode",
                    appName = "Demo KNode",
                    appVersion = "0.2.0",
                    baseName = "demoKnode",
                    templateType = KNodeProjectTemplateType.NODEJS_CLI,
                    selectedBackends = linkedSetOf(KNodeTargetBackend.JVM, KNodeTargetBackend.WINDOWS),
                    selectedModules = linkedSetOf("fs", "path", "os")
                )

                val created = actions.executeNewProject(config, tempDir)
                expect(created.any { it.name == "build.gradle.kts" }).toBe(true)
                expect(created.any { it.name == "AGENTS.md" }).toBe(true)
                expect(File(tempDir, "settings.gradle.kts").isFile).toBe(true)
                expect(File(tempDir, "src/commonJest/kotlin/com/example/demoknode/KNodeAppJestSuite.kt").isFile).toBe(true)
                val agentsFile = File(tempDir, "AGENTS.md")
                expect(agentsFile.isFile).toBe(true)
                val agentsContent = agentsFile.readText(Charsets.UTF_8)
                expect(agentsContent).toContain("jestJvm")
                expect(agentsContent).toContain("verifyKNodeJestOnlyTests")
                expect(agentsContent).toContain("@JestSuite")

                val initial = actions.inspectTargets(tempDir)
                expect(initial.isKNodeProject).toBe(true)
                expect(initial.backends).toEqual(setOf(KNodeTargetBackend.JVM, KNodeTargetBackend.WINDOWS))
                expect(initial.modules).toContain("fs")

                actions.applyManagedTargets(
                    projectDir = tempDir,
                    backends = setOf(KNodeTargetBackend.JVM, KNodeTargetBackend.ANDROID, KNodeTargetBackend.LINUX),
                    modules = setOf("fs", "http"),
                    extensions = setOf(KNodeExtensionModule.HTMLPARSER),
                    lazyLoadModules = false
                )

                val updated = actions.inspectTargets(tempDir)
                expect(updated.backends).toEqual(
                    setOf(KNodeTargetBackend.JVM, KNodeTargetBackend.ANDROID, KNodeTargetBackend.LINUX)
                )
                expect(updated.extensions).toEqual(setOf(KNodeExtensionModule.HTMLPARSER))
                expect(updated.modules).toEqual(setOf("fs", "http"))
                val propsText = File(tempDir, "gradle.properties").readText(Charsets.UTF_8)
                expect(propsText).toContain("knode.android.companion.enabled=true")
            } finally {
                tempDir.deleteRecursively()
            }
        }
    }
}
