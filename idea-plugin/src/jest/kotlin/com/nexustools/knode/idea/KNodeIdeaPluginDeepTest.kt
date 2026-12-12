package com.nexustools.knode.idea

import com.nexustools.knode.idea.generator.KNodeBuildFileInspector
import com.nexustools.knode.idea.generator.KNodeGradleScriptGenerator
import com.nexustools.knode.idea.generator.KNodeStarterSourceGenerator
import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeProjectTemplateType
import com.nexustools.knode.idea.model.KNodeTargetBackend
import com.nexustools.knode.idea.service.KNodeProjectManagerService
import com.nexustools.knode.idea.ui.KNodeExtensionCheckboxPanel
import com.nexustools.knode.idea.ui.KNodeManageTargetsDialog
import com.nexustools.knode.idea.ui.KNodeNewProjectWizardDialog
import com.nexustools.knode.idea.ui.KNodeTargetCheckboxPanel
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import java.awt.GraphicsEnvironment
import java.io.File
import java.nio.file.Files

@JestSuite
val kNodeIdeaPluginDeepSuite = jestSuite("KNodeIdeaPluginDeep") {
    describe("KNodeProjectConfig validation, sanitization, and backend helpers") {
        it("validates invalid fields and sanitizes package and identifier names") {
            val invalid = KNodeProjectConfig(
                projectName = " ",
                appId = "nodot",
                baseName = "",
                selectedBackends = emptySet()
            )
            val errors = invalid.validate()
            expect(errors).toHaveLength(4)

            expect(KNodeProjectConfig.sanitizePackageName("")).toBe("com.example.knodeapp")
            expect(KNodeProjectConfig.sanitizePackageName("123.My-App.45")).toBe("pkg123.myapp.pkg45")
            expect(KNodeProjectConfig.sanitizeIdentifier("")).toBe("knodeApp")
            expect(KNodeProjectConfig.sanitizeIdentifier("42-app")).toBe("app42app")

            expect(KNodeTargetBackend.desktopDefaults()).toContain(KNodeTargetBackend.WINDOWS)
            expect(KNodeTargetBackend.jsAndWasmDefaults()).toEqual(setOf(KNodeTargetBackend.WEB, KNodeTargetBackend.NODEJS))
            expect(KNodeTargetBackend.findByDslCall("  linux() // host")).toBe(KNodeTargetBackend.LINUX)
            expect(KNodeTargetBackend.findByDslCall("unknown()")).toBeNull()

            expect(KNodeExtensionModule.findByIdOrNull(":extensions:ipc")).toBe(KNodeExtensionModule.IPC)
            expect(KNodeExtensionModule.findByIdOrNull("websockets()")).toBe(KNodeExtensionModule.WEBSOCKETS)
            expect(KNodeExtensionModule.findByIdOrNull("nonexistent")).toBeNull()
        }
    }

    describe("KNodeGradleScriptGenerator, KNodeBuildFileInspector, and KNodeStarterSourceGenerator edge cases") {
        val generator = KNodeGradleScriptGenerator()
        val inspector = KNodeBuildFileInspector(generator)
        val starter = KNodeStarterSourceGenerator()

        it("inspects preset calls, vararg modules, mail flags, and handles malformed/non-knode scripts") {
            val presetScript = """
                plugins {
                    id("com.nexustools.knode")
                }
                knode {
                    app {
                        appId = "com.acme.app"
                        appName = "Acme"
                        appVersion = "3.0.0"
                        baseName = "acmeBin"
                    }
                    backends {
                        desktop() // comment
                        mobile()
                    }
                    modules {
                        lazyLoadModules = true
                        modules("fs", "node:path")
                        stringDecoder()
                    }
                    extensions {
                        mail(smtp = false, imap = true, pop3 = true)
                    }
                }
            """.trimIndent()

            val parsed = inspector.inspect(presetScript)
            expect(parsed.isKNodeProject).toBe(true)
            expect(parsed.appId).toBe("com.acme.app")
            expect(parsed.appName).toBe("Acme")
            expect(parsed.appVersion).toBe("3.0.0")
            expect(parsed.baseName).toBe("acmeBin")
            expect(parsed.backends).toContain(KNodeTargetBackend.WINDOWS)
            expect(parsed.backends).toContain(KNodeTargetBackend.ANDROID)
            expect(parsed.lazyLoadModules).toBe(true)
            expect(parsed.modules).toContain("fs")
            expect(parsed.modules).toContain("node:path")
            expect(parsed.modules).toContain("stringDecoder")
            expect(parsed.extensions).toEqual(setOf(KNodeExtensionModule.MAIL_IMAP, KNodeExtensionModule.MAIL_POP3))

            // Updating with empty extensions removes the extensions { ... } block
            val removedExt = inspector.updateConfiguration(
                buildScriptContent = presetScript,
                backends = setOf(KNodeTargetBackend.JVM),
                modules = setOf("string_decoder", "child_process", "worker_threads", "perf_hooks", "async_hooks", "diagnostics_channel", "stream/web", "websocket"),
                extensions = emptySet(),
                lazyLoadModules = false
            )
            expect(removedExt).not.toContain("extensions {")
            expect(removedExt).toContain("stringDecoder()")
            expect(removedExt).toContain("childProcess()")
            expect(removedExt).toContain("workerThreads()")
            expect(removedExt).toContain("perfHooks()")
            expect(removedExt).toContain("asyncHooks()")
            expect(removedExt).toContain("diagnosticsChannel()")
            expect(removedExt).toContain("webstreams()")
            expect(removedExt).toContain("webSocket()")

            // Malformed unclosed knode block does not throw
            val malformed = "knode {\n  backends {\n    jvm()\n"
            val malformedResult = inspector.inspect(malformed)
            expect(malformedResult.isKNodeProject).toBe(true)

            // Non-KNode script gets knode { ... } appended cleanly on update
            val plainBuild = "plugins { kotlin(\"multiplatform\") }\n"
            expect(inspector.inspect(plainBuild).isKNodeProject).toBe(false)
            val appended = inspector.updateConfiguration(plainBuild, emptySet(), setOf("fs"), emptySet())
            expect(appended).toContain("knode {")
            expect(appended).toContain("jvm()")
        }

        it("renders settings, gradle.properties, and starter sources for all 5 template types and targets") {
            for (template in KNodeProjectTemplateType.values()) {
                val cfg = KNodeProjectConfig(
                    projectName = "Template${template.name}",
                    appId = "com.example.tpl",
                    templateType = template,
                    selectedBackends = KNodeTargetBackend.allTargets(),
                    useLocalCompositeKNode = false
                )
                val settings = generator.generateSettingsGradleKts(cfg)
                expect(settings).not.toContain("includeBuild(")
                val sources = starter.generateStarterSources(cfg)
                expect(sources.keys).toContain("src/jvmMain/kotlin/com/example/tpl/Main.kt")
                expect(sources.keys).toContain("src/mingwX64Main/kotlin/com/example/tpl/Main.kt")
                expect(sources.keys).toContain("src/macosMain/kotlin/com/example/tpl/Main.kt")
                expect(sources.keys).toContain("src/linuxMain/kotlin/com/example/tpl/Main.kt")
                expect(sources.keys).toContain("src/androidMain/kotlin/com/example/tpl/AndroidBootstrap.kt")
                expect(sources.keys).toContain("src/jsWebMain/kotlin/com/example/tpl/WebMain.kt")
                expect(sources.keys).toContain("src/jsNodeMain/kotlin/com/example/tpl/NodeMain.kt")
            }

            val noAndroidProps = generator.generateGradleProperties(
                KNodeProjectConfig(selectedBackends = setOf(KNodeTargetBackend.JVM))
            )
            expect(noAndroidProps).not.toContain("knode.android.companion.enabled")
        }
    }

    describe("KNodeProjectManagerService and Swing UI panels/dialogs") {
        it("validates createProject, resolves shared/build.gradle.kts, and updates Android properties") {
            val tmpDir = Files.createTempDirectory("knode-idea-svc-").toFile()
            try {
                val service = KNodeProjectManagerService()
                expect {
                    service.createProject(KNodeProjectConfig(projectName = " ", appId = "bad"), tmpDir)
                }.toThrow(IllegalArgumentException::class)

                val emptyDir = File(tmpDir, "empty").apply { mkdirs() }
                expect(service.inspectProject(emptyDir).isKNodeProject).toBe(false)
                expect {
                    service.updateProjectConfiguration(emptyDir, setOf(KNodeTargetBackend.JVM), emptySet(), emptySet())
                }.toThrow(IllegalStateException::class)

                // shared/build.gradle.kts fallback
                val sharedProject = File(tmpDir, "kmp-shared").apply {
                    File(this, "shared").mkdirs()
                    File(this, "shared/build.gradle.kts").writeText("knode {\n  backends {\n    android()\n  }\n}\n")
                    File(this, "gradle.properties").writeText("knode.android.companion.enabled=true\n")
                }
                expect(service.inspectProject(sharedProject).backends).toEqual(setOf(KNodeTargetBackend.ANDROID))
                service.updateProjectConfiguration(
                    projectDir = sharedProject,
                    backends = setOf(KNodeTargetBackend.JVM),
                    modules = setOf("fs"),
                    extensions = emptySet()
                )
                expect(File(sharedProject, "gradle.properties").readText()).toContain("knode.android.companion.enabled=false")
            } finally {
                tmpDir.deleteRecursively()
            }
        }

        it("enforces transitive extension dependencies, web warnings, and locked selections on UI panels") {
            val extPanel = KNodeExtensionCheckboxPanel(initialTargets = setOf(KNodeTargetBackend.WEB))
            val ipcCheckbox = extPanel.checkboxFor(KNodeExtensionModule.IPC)!!
            expect(ipcCheckbox.toolTipText).toContain("Excluded on Web Browser target")

            var changedSet: Set<KNodeExtensionModule> = emptySet()
            extPanel.setOnSelectionChanged { changedSet = it }
            extPanel.checkboxFor(KNodeExtensionModule.SOCKETIO_SERVER)!!.doClick()
            expect(changedSet).toContain(KNodeExtensionModule.SOCKETIO)
            expect(changedSet).toContain(KNodeExtensionModule.WEBSOCKETS_SERVER)
            expect(changedSet).toContain(KNodeExtensionModule.WEBSOCKETS)

            extPanel.setLockedRequiredExtensions(mapOf(KNodeExtensionModule.IPC to setOf("test-lock")))
            extPanel.setSelectedExtensions(emptySet())
            expect(extPanel.selectedExtensions()).toContain(KNodeExtensionModule.IPC)

            val targetPanel = KNodeTargetCheckboxPanel(setOf(KNodeTargetBackend.JVM))
            targetPanel.checkboxFor(KNodeTargetBackend.LINUX)!!.doClick()
            expect(targetPanel.selectedTargets()).toContain(KNodeTargetBackend.LINUX)

            if (!GraphicsEnvironment.isHeadless()) {
                val tmpDir = Files.createTempDirectory("knode-idea-dlg-").toFile()
                try {
                    val wizard = KNodeNewProjectWizardDialog(initialDirectory = tmpDir)
                    try {
                        val cfg = wizard.buildConfig()
                        expect(cfg.projectName).toBe("KNodeApp")
                        expect(wizard.createdDirectory).toBeNull()
                    } finally {
                        wizard.dispose()
                    }

                    KNodeProjectManagerService().createProject(KNodeProjectConfig(projectName = "DlgApp"), tmpDir)
                    val manageDlg = KNodeManageTargetsDialog(projectDir = tmpDir)
                    try {
                        expect(manageDlg.selectedModuleNames()).toContain("fs")
                        expect(manageDlg.applied).toBe(false)
                    } finally {
                        manageDlg.dispose()
                    }
                } finally {
                    tmpDir.deleteRecursively()
                }
            }
        }
    }
}
