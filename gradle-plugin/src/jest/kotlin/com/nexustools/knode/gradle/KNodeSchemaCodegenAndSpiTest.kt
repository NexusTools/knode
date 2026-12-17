package com.nexustools.knode.gradle

import com.nexustools.knode.gradle.spi.KNodeExtensionBuildContext
import com.nexustools.knode.gradle.spi.KNodeExtensionContributorRegistry
import com.nexustools.knode.gradle.spi.KNodeSchemaCodegenEngine
import com.nexustools.knode.gradle.spi.KNodeSchemaColorTypeAdapter
import com.nexustools.knode.gradle.spi.KNodeSchemaExtensionContributor
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.gradle.api.GradleException
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import java.io.File
import java.nio.file.Files

@JestSuite
val kNodeSchemaCodegenAndSpiSuite = jestSuite("KNodeSchemaCodegenAndSpi") {
    describe("KNodeSchemaCodegenEngine and KNodeSchemaExtensionContributor") {
        it("discovers KNodeSchemaExtensionContributor via ServiceLoader and respects externalManaged option") {
            val contributors = KNodeExtensionContributorRegistry.discoverContributors()
            expect(contributors.any { it.id == "schema" }).toBe(true)

            val standaloneCtx = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "demo",
                appId = "com.example.demo",
                appName = "Demo",
                appVersion = "1.0.0",
                baseName = "demo",
                generatedPackageName = "com.example.demo.generated",
                enabledExtensionModulePaths = setOf(KNodeExtensionsConfig.MODULE_SCHEMA)
            )
            expect(KNodeSchemaExtensionContributor.isEnabled(standaloneCtx)).toBe(true)
            expect(KNodeSchemaExtensionContributor.isExternallyManaged(standaloneCtx)).toBe(false)
            expect(KNodeSchemaExtensionContributor.additionalGradleDependencies(KNodeTargetScope.JVM, standaloneCtx))
                .toContain(KNodeExtensionsConfig.MODULE_BINARY_CODECS)
            expect(KNodeSchemaExtensionContributor.providerInstallerCalls(KNodeTargetScope.JVM, standaloneCtx))
                .toContain("com.example.demo.generated.GeneratedSchemaRegistrar.ensureRegistered()")

            val managedCtx = KNodeExtensionBuildContext(
                projectRootDir = File("."),
                projectName = "demo",
                appId = "com.example.demo",
                appName = "Demo",
                appVersion = "1.0.0",
                baseName = "demo",
                generatedPackageName = "com.example.demo.generated",
                enabledExtensionModulePaths = setOf(KNodeExtensionsConfig.MODULE_SCHEMA),
                extensionOptions = mapOf(KNodeSchemaExtensionContributor.OPTION_EXTERNAL_MANAGED to "true")
            )
            expect(KNodeSchemaExtensionContributor.isExternallyManaged(managedCtx)).toBe(true)
            expect(KNodeSchemaExtensionContributor.providerInstallerCalls(KNodeTargetScope.JVM, managedCtx)).toHaveLength(0)
        }

        it("generates standalone KNode SchemaDescriptors using SchemaBinaryCodec with 1 type per file") {
            val tempRoot = Files.createTempDirectory("knode-schema-codegen-").toFile()
            try {
                val srcDir = File(tempRoot, "src/commonMain/kotlin/com/demo/model").apply { mkdirs() }
                val outDir = File(tempRoot, "build/generated/knode/schema/commonMain/kotlin")

                File(srcDir, "DemoModels.kt").writeText(
                    """
                    package com.demo.model

                    import com.nexustools.knode.schema.SchemaData
                    import com.nexustools.knode.schema.SchemaEnabledWhen
                    import com.nexustools.knode.schema.SchemaField
                    import com.nexustools.knode.schema.SchemaIgnore
                    import com.nexustools.knode.schema.SchemaVisibleWhen
                    import com.nexustools.knode.schema.SchemaWidgetHint

                    enum class RenderQuality {
                        LOW,
                        HIGH
                    }

                    @SchemaData(id = "audio_cfg", title = "Audio Config")
                    data class AudioConfig(
                        @SchemaField(min = 0.0, max = 100.0, unit = "%")
                        val volume: Int = 80,
                        val muted: Boolean = false
                    )

                    @SchemaData(id = "app_settings", title = "App Settings", description = "Main profile")
                    data class AppSettings(
                        val enabled: Boolean = true,
                        val maxSizeMb: Long = 2048L,
                        @SchemaField(min = 0.0, max = 1.0, step = 0.05, precision = 2)
                        val opacity: Float = 0.9f,
                        @SchemaField(group = "video", legacyKeys = ["legacy_scale"])
                        val scale: Double = 1.5,
                        @SchemaField(required = true, maxLength = 64, placeholder = "Profile name")
                        val name: String = "Default",
                        @SchemaField(widgetHint = SchemaWidgetHint.COLOR)
                        val accentHex: String = "#ff8800",
                        val quality: RenderQuality = RenderQuality.HIGH,
                        val tags: List<String> = listOf("hdr", "stereo"),
                        val audio: AudioConfig = AudioConfig(),
                        @SchemaVisibleWhen(field = "enabled")
                        @SchemaEnabledWhen(field = "quality", equalsValue = "HIGH")
                        val highBitrateKbps: Int = 12000,
                        @SchemaIgnore
                        val transientCacheKey: String = "tmp"
                    )
                    """.trimIndent(),
                    Charsets.UTF_8
                )

                val generated = KNodeSchemaCodegenEngine.generateSchemaSources(
                    sourceDirectories = listOf(File(tempRoot, "src/commonMain/kotlin")),
                    outputDirectory = outDir,
                    registrarPackageName = "com.demo.generated"
                )
                expect(generated).toHaveLength(3)

                val audioFile = File(outDir, "com/demo/model/AudioConfigSchemaDescriptor.kt")
                val appFile = File(outDir, "com/demo/model/AppSettingsSchemaDescriptor.kt")
                val registrarFile = File(outDir, "com/demo/generated/GeneratedSchemaRegistrar.kt")
                expect(audioFile.isFile).toBe(true)
                expect(appFile.isFile).toBe(true)
                expect(registrarFile.isFile).toBe(true)

                val topLevelTypeRegex = Regex("""(?m)^(?:object|class|interface|enum\s+class)\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
                for (genFile in listOf(audioFile, appFile, registrarFile)) {
                    val text = genFile.readText(Charsets.UTF_8)
                    val declaredTypes = topLevelTypeRegex.findAll(text).map { it.groupValues[1] }.toList()
                    expect(declaredTypes).toHaveLength(1)
                    expect(declaredTypes.first()).toBe(genFile.nameWithoutExtension)
                }

                val appText = appFile.readText(Charsets.UTF_8)
                expect(appText).toContain("import com.nexustools.knode.schema.*")
                expect(appText).toContain("SchemaBinaryCodec.toBinaryValue(")
                expect(appText).toContain("SchemaBinaryCodec.fromBinaryValue(")
                expect(appText).toContain("ColorFieldSpec(")
                expect(appText).not.toContain("saveTo(")
                expect(appText).not.toContain("loadFrom(")
                expect(appText).not.toContain("PreferenceStore")
                expect(appText).not.toContain("transientCacheKey")

                val registrarText = registrarFile.readText(Charsets.UTF_8)
                expect(registrarText).toContain("import com.nexustools.knode.schema.SchemaRegistry")
                expect(registrarText).toContain("SchemaRegistry.register(com.demo.model.AudioConfigSchemaDescriptor, com.demo.model.AudioConfig::class)")
                expect(registrarText).toContain("SchemaRegistry.register(com.demo.model.AppSettingsSchemaDescriptor, com.demo.model.AppSettings::class)")
            } finally {
                tempRoot.deleteRecursively()
            }
        }

        it("supports custom KNodeSchemaColorTypeAdapter and wires generateKNodeSchemas task in KNodeGradlePlugin") {
            val tempRoot = Files.createTempDirectory("knode-schema-task-").toFile()
            try {
                val srcDir = File(tempRoot, "src/commonMain/kotlin/com/example/cfg").apply { mkdirs() }
                File(srcDir, "ThemeModel.kt").writeText(
                    """
                    package com.example.cfg

                    import com.nexustools.knode.schema.SchemaData
                    import com.example.color.CustomColor

                    @SchemaData(id = "theme")
                    data class ThemeModel(
                        val tint: CustomColor = CustomColor.BLACK
                    )
                    """.trimIndent(),
                    Charsets.UTF_8
                )

                val adapter = KNodeSchemaColorTypeAdapter(
                    simpleName = "CustomColor",
                    qualifiedName = "com.example.color.CustomColor",
                    defaultExpr = "CustomColor.BLACK",
                    nullableExprTemplate = { rawExpr, defaultRef ->
                        "$rawExpr.let { (f, v) -> if (!f) $defaultRef else if (v == null) null else CustomColor.parse(v.toString()) }"
                    },
                    nonNullExprTemplate = { rawExpr, defaultRef ->
                        "$rawExpr.let { (f, v) -> if (!f) $defaultRef else CustomColor.parse(v.toString()) }"
                    },
                    defaultHexTemplate = { defaultRef, _ -> "$defaultRef.toHex()" }
                )

                val outMap = KNodeSchemaCodegenEngine.generateSchemaSourcesToMap(
                    sourceDirectories = listOf(File(tempRoot, "src/commonMain/kotlin")),
                    registrarPackageName = "com.example.generated",
                    colorTypeAdapter = adapter
                )
                val themeCode = outMap["com/example/cfg/ThemeModelSchemaDescriptor.kt"] ?: ""
                expect(themeCode).toContain("import com.example.color.CustomColor")
                expect(themeCode).toContain("ColorFieldSpec(")
                expect(themeCode).toContain("defaultValue = defaults.tint.toHex()")

                val proj = ProjectBuilder.builder().withName("schemaApp").withProjectDir(tempRoot).build()
                proj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                proj.plugins.apply(KNodeGradlePlugin::class.java)
                val knodeExt = proj.extensions.getByType(KNodeExtension::class.java)
                knodeExt.apply {
                    app {
                        appId = "com.example.cfg"
                        baseName = "schemaapp"
                    }
                    backends {
                        jvm()
                    }
                    extensions {
                        schema()
                    }
                }
                (proj as ProjectInternal).evaluate()

                val task = proj.tasks.findByName(KNodeSchemaExtensionContributor.TASK_GENERATE_KNODE_SCHEMAS) as? KNodeGenerateSchemasTask
                expect(task).toBeNotNull()
                task!!.generateSchemas()

                val generatedDescriptor = File(
                    tempRoot,
                    "build/generated/knode/schema/commonMain/kotlin/com/example/cfg/ThemeModelSchemaDescriptor.kt"
                )
                expect(generatedDescriptor.isFile).toBe(true)

                val brokenRoot = File(tempRoot, "brokenSrc").apply { mkdirs() }
                File(brokenRoot, "Broken.kt").writeText("@SchemaData\nclass Broken(")
                expect {
                    KNodeSchemaCodegenEngine.generateSchemaSourcesToMap(
                        sourceDirectories = listOf(brokenRoot),
                        registrarPackageName = "com.example.broken"
                    )
                }.toThrow(GradleException::class)
            } finally {
                tempRoot.deleteRecursively()
            }
        }
    }
}
