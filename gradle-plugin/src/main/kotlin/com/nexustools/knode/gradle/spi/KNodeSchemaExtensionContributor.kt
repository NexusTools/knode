package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeExtensionsConfig
import com.nexustools.knode.gradle.KNodeGenerateSchemasTask
import com.nexustools.knode.gradle.KNodeGradlePlugin
import com.nexustools.knode.gradle.KNodeTargetScope
import org.gradle.api.Project
import java.io.File

/**
 * Built-in `ServiceLoader`-registered [KNodeExtensionContributor] for `:extensions:schema`.
 *
 * Emits `generateKNodeSchemas` and injects `GeneratedSchemaRegistrar.ensureRegistered()` into
 * `KNodeGeneratedBootstrap` for standalone KNode consumers, while deferring cleanly when a
 * downstream framework manages `@SchemaData` codegen externally via [OPTION_EXTERNAL_MANAGED].
 */
open class KNodeSchemaExtensionContributor : KNodeExtensionContributor {

    override val id: String = "schema"

    override val triggerModulePaths: Set<String> = setOf(KNodeExtensionsConfig.MODULE_SCHEMA)

    open fun isExternallyManaged(context: KNodeExtensionBuildContext): Boolean =
        context.extensionOptions[OPTION_EXTERNAL_MANAGED]?.trim()?.equals("true", ignoreCase = true) == true ||
            context.extensionOptions[OPTION_SCHEMA_MANAGED_BY_FRAMEWORK]?.trim()?.equals("true", ignoreCase = true) == true

    override fun additionalGradleDependencies(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> =
        if (isEnabled(context)) listOf(KNodeExtensionsConfig.MODULE_BINARY_CODECS) else emptyList()

    override fun annotationScanSpec(): KNodeAnnotationScanSpec =
        KNodeAnnotationScanSpec(
            annotationSimpleNames = setOf("SchemaData"),
            annotationQualifiedNames = setOf("com.nexustools.knode.schema.SchemaData")
        )

    override fun providerInstallerCalls(
        scope: KNodeTargetScope,
        context: KNodeExtensionBuildContext
    ): List<String> {
        if (!isEnabled(context) || isExternallyManaged(context)) {
            return emptyList()
        }
        val registrarPkg = KNodeSchemaCodegenEngine.resolveRegistrarPackage(context)
        return listOf("$registrarPkg.GeneratedSchemaRegistrar.ensureRegistered()")
    }

    override fun configureProject(project: Project, context: KNodeExtensionBuildContext) {
        if (!isEnabled(context) || isExternallyManaged(context)) {
            return
        }
        if (project.tasks.findByName(TASK_GENERATE_KNODE_SCHEMAS) != null) {
            return
        }

        val outDirProvider = project.layout.buildDirectory.dir("generated/knode/schema/commonMain/kotlin")
        val outDirFile = outDirProvider.get().asFile
        val sourceDirs = collectCandidateSourceDirectories(project, outDirFile)

        val taskProvider = project.tasks.register(
            TASK_GENERATE_KNODE_SCHEMAS,
            KNodeGenerateSchemasTask::class.java
        ) {
            group = KNodeGradlePlugin.TASK_GROUP
            description = "Scans @SchemaData data classes and generates KMP SchemaDescriptor implementations and GeneratedSchemaRegistrar."
            codegenEnabled.set(true)
            projectRootPath.set(project.projectDir.absolutePath)
            sourceDirectories.set(sourceDirs.map { it.absolutePath })
            sourceFiles.from(
                sourceDirs.filter { it.isDirectory }.map { dir ->
                    project.fileTree(dir).matching { include("**/*.kt") }
                }
            )
            basePackageName.set(context.generatedPackageName.ifBlank { context.appId })
            configuredRegistrarPackage.set(
                context.extensionOptions[OPTION_REGISTRAR_PACKAGE]?.trim().orEmpty()
            )
            outputDirectory.set(outDirProvider)
        }

        wireGeneratedOutputIntoCommonMain(project, outDirFile)

        project.tasks.configureEach {
            if (name.startsWith("compileKotlin") ||
                name.startsWith("compileTestKotlin") ||
                name.startsWith("compileCommon")
            ) {
                dependsOn(taskProvider)
            }
        }
    }

    private fun collectCandidateSourceDirectories(project: Project, outDirFile: File): List<File> {
        val dirs = linkedMapOf<String, File>()
        val defaults = listOf("src/commonMain/kotlin", "src/common/kotlin", "src/main/kotlin")
        for (rel in defaults) {
            val f = File(project.projectDir, rel)
            if (f.isDirectory) {
                val canonical = f.canonicalFile
                if (canonical != outDirFile.canonicalFile) {
                    dirs.putIfAbsent(canonical.path, canonical)
                }
            }
        }
        val kotlinExt = project.extensions.findByName("kotlin")
        if (kotlinExt != null) {
            val container = kotlinExt.javaClass.methods.firstOrNull {
                it.name == "getSourceSets" && it.parameterCount == 0
            }?.invoke(kotlinExt)
            val commonMain = container?.javaClass?.methods?.firstOrNull {
                it.name == "findByName" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
            }?.invoke(container, "commonMain")
            val kotlinDirSet = commonMain?.javaClass?.methods?.firstOrNull {
                it.name == "getKotlin" && it.parameterCount == 0
            }?.invoke(commonMain)
            val srcDirs = kotlinDirSet?.javaClass?.methods?.firstOrNull {
                it.name == "getSrcDirs" && it.parameterCount == 0
            }?.invoke(kotlinDirSet) as? Iterable<*>
            if (srcDirs != null) {
                for (entry in srcDirs) {
                    val f = (entry as? File) ?: continue
                    val canonical = f.canonicalFile
                    if (canonical != outDirFile.canonicalFile &&
                        !canonical.path.startsWith(project.layout.buildDirectory.get().asFile.canonicalPath)
                    ) {
                        dirs.putIfAbsent(canonical.path, canonical)
                    }
                }
            }
        }
        return dirs.values.toList()
    }

    private fun wireGeneratedOutputIntoCommonMain(project: Project, outDirFile: File) {
        val kotlinExt = project.extensions.findByName("kotlin") ?: return
        val container = kotlinExt.javaClass.methods.firstOrNull {
            it.name == "getSourceSets" && it.parameterCount == 0
        }?.invoke(kotlinExt) ?: return
        val commonMain = container.javaClass.methods.firstOrNull {
            it.name == "findByName" && it.parameterCount == 1 && it.parameterTypes[0] == String::class.java
        }?.invoke(container, "commonMain") ?: return
        val kotlinDirSet = commonMain.javaClass.methods.firstOrNull {
            it.name == "getKotlin" && it.parameterCount == 0
        }?.invoke(commonMain) ?: return
        kotlinDirSet.javaClass.methods.firstOrNull {
            it.name == "srcDir" && it.parameterCount == 1
        }?.invoke(kotlinDirSet, outDirFile)
    }

    companion object : KNodeSchemaExtensionContributor() {
        const val OPTION_REGISTRAR_PACKAGE: String = "schemaRegistrarPackage"
        const val OPTION_EXTERNAL_MANAGED: String = "knode.schema.externalManaged"
        const val OPTION_SCHEMA_MANAGED_BY_FRAMEWORK: String = "schemaManagedByFramework"
        const val TASK_GENERATE_KNODE_SCHEMAS: String = "generateKNodeSchemas"
    }
}
