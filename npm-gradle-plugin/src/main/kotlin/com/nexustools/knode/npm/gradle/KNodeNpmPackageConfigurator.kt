package com.nexustools.knode.npm.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.TaskReference
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.targets.js.dsl.KotlinJsBinaryMode
import org.jetbrains.kotlin.gradle.targets.js.ir.JsIrBinary
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import java.io.File
import java.util.Collections
import java.util.WeakHashMap

/**
 * Configures a Kotlin/JS Node target for standalone npm library packaging, selective KNode
 * runtime initialization, TypeScript declaration flattening, verification, packing, and publishing.
 */
object KNodeNpmPackageConfigurator {
    const val TASK_GROUP = "knode npm"
    const val TASK_GENERATE_BOOTSTRAP = "generateKNodeNpmBootstrap"
    const val TASK_GENERATE_DTS_ENTRY = "generateNpmDtsEntry"
    const val TASK_PACKAGE_MODULE = "packageNpmModule"
    const val TASK_VERIFY_PACKAGE = "verifyNpmPackage"
    const val TASK_PACK_MODULE = "packNpmModule"
    const val TASK_PUBLISH_MODULE = "publishNpmModule"
    const val DEFAULT_KNODE_VERSION = "0.1.0-SNAPSHOT"

    private val configuredTargets: MutableSet<Any> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    /**
     * Resolves the target Kotlin/JS Node target using [explicitTargetName] if non-blank,
     * otherwise preferring `jsNode` when dual `jsWeb`/`jsNode` targets exist, falling back to `js`.
     */
    fun resolveJsNodeTarget(
        kmp: KotlinMultiplatformExtension,
        explicitTargetName: String = ""
    ): KotlinJsIrTarget? {
        val explicit = explicitTargetName.trim()
        if (explicit.isNotEmpty()) {
            return kmp.targets.findByName(explicit) as? KotlinJsIrTarget
        }
        val jsNode = kmp.targets.findByName("jsNode") as? KotlinJsIrTarget
        if (jsNode != null) return jsNode

        val defaultJs = kmp.targets.findByName("js") as? KotlinJsIrTarget
        if (defaultJs != null) return defaultJs

        val jsTargets = kmp.targets.withType(KotlinJsIrTarget::class.java)
            .filter { it.platformType == KotlinPlatformType.js }
        return jsTargets.firstOrNull { it.isNodejsConfigured } ?: jsTargets.firstOrNull()
    }

    /**
     * Configures the resolved Node JS target, selective bootstrap task, and npm packaging/verification tasks.
     */
    fun configure(project: Project, config: KNodeNpmPackageConfig) {
        if (!config.enabled) return

        val kmp = project.extensions.findByType(KotlinMultiplatformExtension::class.java) ?: return
        val jsTarget = resolveJsNodeTarget(kmp, config.jsTargetName)
        if (jsTarget == null) {
            if (config.packageName.isNotBlank() || config.jsTargetName.isNotBlank()) {
                val hint = config.jsTargetName.trim().ifEmpty { "jsNode/js" }
                throw GradleException(
                    "Could not find Kotlin/JS target '$hint' in project '${project.path}' for knodeNpm packaging."
                )
            }
            return
        }

        val effectivePkgName = config.packageName.trim().ifEmpty { project.name }
        val sanitizedSlug = KNodeNpmPackageConfig.sanitizeModuleName(effectivePkgName)

        if (configuredTargets.add(jsTarget)) {
            jsTarget.nodejs()
            if (config.moduleFormat == KNodeNpmModuleFormat.ESM) {
                jsTarget.useEsModules()
            } else {
                jsTarget.useCommonJs()
            }
            jsTarget.generateTypeScriptDefinitions()
            jsTarget.compilerOptions.moduleName.set(sanitizedSlug)

            val existingArgs = jsTarget.compilerOptions.freeCompilerArgs.orNull.orEmpty()
            for (flag in listOf("-opt-in=kotlin.js.ExperimentalJsExport", "-opt-in=kotlin.ExperimentalStdlibApi")) {
                if (flag !in existingArgs) {
                    jsTarget.compilerOptions.freeCompilerArgs.add(flag)
                }
            }
        }

        val mainComp = jsTarget.compilations.getByName("main")
        val prodLib = findOrCreateProductionLibrary(jsTarget, mainComp)

        if (config.autoInstallKNodeRuntime) {
            addNodeJsDependencyIfAbsent(project, mainComp.defaultSourceSet.implementationConfigurationName)
        }

        val bootstrapPkg = "com.nexustools.knode.npm.generated." +
            sanitizedSlug.replace(Regex("[^A-Za-z0-9_]"), "_").trim('_').ifEmpty { "pkg" }
        val bootstrapOutDir = project.layout.buildDirectory.dir("generated/sources/knodeNpm/${jsTarget.name}/kotlin")
        val bootstrapTask = registerOrConfigure<KNodeGenerateNpmBootstrapTask>(
            project = project,
            name = TASK_GENERATE_BOOTSTRAP
        ) {
            group = TASK_GROUP
            description = "Generates selective Node.js runtime bootstrap for $effectivePkgName."
            autoInstallKNodeRuntime.set(config.autoInstallKNodeRuntime)
            bootstrapPackage.set(bootstrapPkg)
            requiredNodeBuiltins.set(config.requiredNodeBuiltins.toList())
            bootstrapPreloadCalls.set(config.bootstrapPreloadCalls.toList())
            outputDir.set(bootstrapOutDir)
        }

        val resolvedBootstrapDir = bootstrapOutDir.get().asFile
        if (resolvedBootstrapDir !in mainComp.defaultSourceSet.kotlin.srcDirs) {
            mainComp.defaultSourceSet.kotlin.srcDir(bootstrapTask.flatMap { it.outputDir })
        }
        mainComp.compileTaskProvider.configure {
            dependsOn(bootstrapTask)
        }

        val linkSyncTask = prodLib.linkSyncTask
        val projectLayout = project.layout
        val jsTargetName = jsTarget.name
        val gradleModuleSlug = if (project.path == ":") {
            project.name
        } else {
            "${project.rootProject.name}${project.path.replace(':', '-')}"
        }
        val matchingDtsProviders = project.tasks.names
            .filter { taskName ->
                taskName.contains(jsTargetName, ignoreCase = true) &&
                    taskName.contains("ProductionLibrary", ignoreCase = true) &&
                    taskName.contains("TypeScript", ignoreCase = true) &&
                    !taskName.contains("Validate", ignoreCase = true)
            }
            .map { project.tasks.named(it) }

        val dtsEntryTask = registerOrConfigure<KNodeGenerateNpmDtsEntryTask>(
            project = project,
            name = TASK_GENERATE_DTS_ENTRY
        ) {
            group = TASK_GROUP
            description = "Flattens Kotlin/JS TypeScript declarations and emits dist/ entrypoints for $effectivePkgName."
            inputSyncDir.set(linkSyncTask.flatMap { sync -> projectLayout.dir(sync.destinationDirectory) })
            moduleBaseName.set(sanitizedSlug)
            gradleModuleBaseName.set(gradleModuleSlug)
            moduleFormat.set(config.moduleFormat)
            externalModulePackages.set(config.externalModulePackages.toMap())
            restParameterMethods.set(config.restParameterMethods.mapValues { it.value.toList() })
            if (config.defaultExportSymbol.isNotBlank()) {
                defaultExportSymbol.set(config.defaultExportSymbol.trim())
            }
            outputDistDir.set(projectLayout.buildDirectory.dir("generated/knodeNpmDist/$sanitizedSlug"))
            dependsOn(linkSyncTask)
            for (dtsProvider in matchingDtsProviders) {
                additionalDtsDirs.from(dtsProvider.map { it.outputs.files })
                dependsOn(dtsProvider)
            }
        }

        val packageTask = registerOrConfigure<KNodePackageNpmModuleTask>(
            project = project,
            name = TASK_PACKAGE_MODULE
        ) {
            group = TASK_GROUP
            (this as Task).description = "Assembles standalone npm package directory for $effectivePkgName."
            distInputDir.set(dtsEntryTask.flatMap { it.outputDistDir })
            packageName.set(effectivePkgName)
            packageVersion.set(config.packageVersion.trim().ifEmpty { "1.0.0" })
            packageDescription.set(config.description)
            license.set(config.license)
            author.set(config.author)
            homepage.set(config.homepage)
            repositoryUrl.set(config.repositoryUrl)
            keywords.set(config.keywords.toList())
            publishAccess.set(config.publishAccess)
            registryUrl.set(config.registryUrl)
            enginesNode.set(config.enginesNode)
            moduleFormat.set(config.moduleFormat)
            dependencies.set(config.dependencies.toMap())
            optionalDependencies.set(config.optionalDependencies.toMap())
            peerDependencies.set(config.peerDependencies.toMap())
            customExports.set(config.exports.toMap())
            if (config.readmeFile != null) {
                readmeFile.set(config.readmeFile)
            }
            if (config.licenseFile != null) {
                licenseFile.set(config.licenseFile)
            }
            val extraEntries = config.extraFiles.entries.filter { it.value.isFile }
            extraSourceFiles.setFrom(extraEntries.map { it.value })
            extraFileTargetPaths.set(extraEntries.associate { (dest, file) -> file.absolutePath to dest })
            bin.set(config.bin.toMap())
            val extraDirEntries = config.extraDirectories.entries.filter { it.value.isDirectory }
            extraDirectoryRoots.setFrom(extraDirEntries.map { it.value })
            extraDirectoryTargetPaths.set(extraDirEntries.associate { (dest, dir) -> dir.absolutePath to dest })
            outputPackageDir.set(project.layout.buildDirectory.dir("npm/$sanitizedSlug"))
            dependsOn(dtsEntryTask)
        }

        val verifyTask = registerOrConfigure<KNodeVerifyNpmPackageTask>(
            project = project,
            name = TASK_VERIFY_PACKAGE
        ) {
            group = "verification"
            description = "Verifies package.json, .d.ts hygiene, tsc typechecking, npm pack, and ESM execution for $effectivePkgName."
            packageDir.set(packageTask.flatMap { it.outputPackageDir })
            packageName.set(effectivePkgName)
            typeCheckConsumerSnippet.set(config.typeCheckConsumerSnippet)
            smokeTestScript.set(config.smokeTestScript)
            siblingPackageDirs.convention(emptyMap())
            dependsOn(packageTask)
        }
        wireSiblingPackageDependencies(project, config, verifyTask)

        registerOrConfigure<KNodePackNpmModuleTask>(
            project = project,
            name = TASK_PACK_MODULE
        ) {
            group = TASK_GROUP
            description = "Creates npm .tgz tarball for $effectivePkgName."
            packageDir.set(packageTask.flatMap { it.outputPackageDir })
            outputDir.set(project.layout.buildDirectory.dir("npm-tarballs/$sanitizedSlug"))
            dependsOn(packageTask)
        }

        val confirmProp = project.providers.gradleProperty("npmPublishConfirm")
            .map { it.equals("true", ignoreCase = true) }
            .orElse(false)
        registerOrConfigure<KNodePublishNpmModuleTask>(
            project = project,
            name = TASK_PUBLISH_MODULE
        ) {
            group = TASK_GROUP
            description = "Publishes $effectivePkgName to npm (defaults to --dry-run unless -PnpmPublishConfirm=true)."
            packageDir.set(packageTask.flatMap { it.outputPackageDir })
            publishAccess.set(config.publishAccess)
            publishTag.set(config.publishTag)
            registryUrl.set(config.registryUrl)
            dryRun.set(confirmProp.map { !it })
            dependsOn(verifyTask)
        }
    }

    private fun findOrCreateProductionLibrary(
        jsTarget: KotlinJsIrTarget,
        mainComp: org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrCompilation
    ): JsIrBinary {
        val findExisting = {
            jsTarget.binaries.filterIsInstance<JsIrBinary>().firstOrNull {
                it.compilation == mainComp &&
                    it.mode == KotlinJsBinaryMode.PRODUCTION &&
                    it.linkTaskName.contains("Library", ignoreCase = true)
            }
        }
        return findExisting()
            ?: jsTarget.binaries.library(mainComp).first { it.mode == KotlinJsBinaryMode.PRODUCTION }
    }

    private fun addNodeJsDependencyIfAbsent(project: Project, configName: String) {
        val cfg = project.configurations.findByName(configName) ?: return
        val root = project.rootProject
        val nodeJsProj = root.findProject(":nodejs")
        val isKNodeReactor = nodeJsProj != null &&
            nodeJsProj !== project &&
            (root.name == "knode" || root.group.toString().startsWith("com.nexustools.knode"))
        val notation: Any = if (isKNodeReactor) {
            nodeJsProj!!
        } else {
            "com.nexustools.knode:nodejs:$DEFAULT_KNODE_VERSION"
        }

        val alreadyPresent = cfg.dependencies.any { dep ->
            when (notation) {
                is Project -> dep is ProjectDependency && dep.path == notation.path
                is String -> "${dep.group}:${dep.name}" == "com.nexustools.knode:nodejs"
                else -> false
            }
        }
        if (!alreadyPresent) {
            project.dependencies.add(configName, notation)
        }
    }

    private fun wireSiblingPackageDependencies(
        project: Project,
        config: KNodeNpmPackageConfig,
        verifyTask: TaskProvider<KNodeVerifyNpmPackageTask>
    ) {
        val rootSeeds = (config.externalModulePackages.values +
            config.dependencies.keys +
            config.peerDependencies.keys +
            config.optionalDependencies.keys)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        if (rootSeeds.isEmpty()) return

        data class SiblingNode(
            val subproject: Project,
            val packageTask: KNodePackageNpmModuleTask,
            val referencedPackages: Set<String>
        )

        fun attachSiblings() {
            val byPkgName = linkedMapOf<String, SiblingNode>()
            for (sub in project.rootProject.subprojects) {
                if (sub === project) continue
                val sibPkgTask = sub.tasks.findByName(TASK_PACKAGE_MODULE) as? KNodePackageNpmModuleTask ?: continue
                val sibPkgName = sibPkgTask.packageName.orNull?.trim().orEmpty()
                if (sibPkgName.isEmpty()) continue
                val sibDtsTask = sub.tasks.findByName(TASK_GENERATE_DTS_ENTRY) as? KNodeGenerateNpmDtsEntryTask
                val refs = buildSet {
                    addAll(sibPkgTask.dependencies.orNull.orEmpty().keys)
                    addAll(sibPkgTask.peerDependencies.orNull.orEmpty().keys)
                    addAll(sibPkgTask.optionalDependencies.orNull.orEmpty().keys)
                    if (sibDtsTask != null) {
                        addAll(sibDtsTask.externalModulePackages.orNull.orEmpty().values)
                    }
                    sub.extensions.findByType(KNodeNpmPackageConfig::class.java)?.let { sibCfg ->
                        addAll(sibCfg.externalModulePackages.values)
                        addAll(sibCfg.dependencies.keys)
                        addAll(sibCfg.peerDependencies.keys)
                    }
                }.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                byPkgName[sibPkgName] = SiblingNode(sub, sibPkgTask, refs)
            }

            val siblingDirs = linkedMapOf<String, File>()
            val siblingTasks = mutableListOf<TaskProvider<*>>()
            val includedTaskRefs = mutableListOf<TaskReference>()
            val visited = linkedSetOf<String>()
            val queue = ArrayDeque<String>()
            for (seed in rootSeeds) {
                if (seed in byPkgName && visited.add(seed)) {
                    queue.addLast(seed)
                }
            }
            while (queue.isNotEmpty()) {
                val pkgName = queue.removeFirst()
                val node = byPkgName[pkgName] ?: continue
                siblingDirs[pkgName] = node.packageTask.outputPackageDir.get().asFile
                siblingTasks.add(node.subproject.tasks.named(TASK_PACKAGE_MODULE))
                for (nextPkg in node.referencedPackages) {
                    if (nextPkg in byPkgName && visited.add(nextPkg)) {
                        queue.addLast(nextPkg)
                    }
                }
            }

            val includedBuildsList = project.gradle.includedBuilds
            if (includedBuildsList.isNotEmpty()) {
                val allIncludedBuilds = mutableListOf<org.gradle.api.initialization.IncludedBuild>()
                val seenBuildDirs = linkedSetOf<File>()
                val buildQueue = ArrayDeque<org.gradle.api.initialization.IncludedBuild>()
                for (inc in includedBuildsList) {
                    val canonical = inc.projectDir.canonicalFile
                    if (seenBuildDirs.add(canonical)) {
                        buildQueue.addLast(inc)
                    }
                }
                while (buildQueue.isNotEmpty()) {
                    val current = buildQueue.removeFirst()
                    allIncludedBuilds.add(current)
                    val nested = try {
                        val method = current.javaClass.getMethod("getTarget")
                        val target = method.invoke(current)
                        val gradleMethod = target?.javaClass?.getMethod("getGradle")
                        val nestedGradle = gradleMethod?.invoke(target) as? org.gradle.api.invocation.Gradle
                        nestedGradle?.includedBuilds.orEmpty()
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    for (inc in nested) {
                        val canonical = inc.projectDir.canonicalFile
                        if (seenBuildDirs.add(canonical)) {
                            buildQueue.addLast(inc)
                        }
                    }
                }

                val pendingExternals = ArrayDeque<Pair<String, String>>()
                for ((rawKey, rawPkg) in config.externalModulePackages) {
                    pendingExternals.addLast(rawKey.trim() to rawPkg.trim())
                }
                for (node in byPkgName.values) {
                    if (node.packageTask.packageName.orNull?.trim() in visited) {
                        val nodeDtsTask = node.subproject.tasks.findByName(TASK_GENERATE_DTS_ENTRY) as? KNodeGenerateNpmDtsEntryTask
                        val nodeExternals = nodeDtsTask?.externalModulePackages?.orNull.orEmpty()
                        for ((rawKey, rawPkg) in nodeExternals) {
                            pendingExternals.addLast(rawKey.trim() to rawPkg.trim())
                        }
                    }
                }

                val resolvedPkgs = siblingDirs.keys.toMutableSet()
                while (pendingExternals.isNotEmpty()) {
                    val (subprojectPath, pkg) = pendingExternals.removeFirst()
                    if (!subprojectPath.startsWith(":") || pkg.isEmpty() || pkg in resolvedPkgs) continue
                    val relPath = subprojectPath.trimStart(':').replace(':', '/')
                    val matchedBuild = allIncludedBuilds.firstOrNull { incBuild ->
                        val baseDir = if (relPath.isEmpty()) incBuild.projectDir else File(incBuild.projectDir, relPath)
                        File(baseDir, "build.gradle.kts").isFile || File(baseDir, "build.gradle").isFile
                    } ?: continue
                    val slug = KNodeNpmPackageConfig.sanitizeModuleName(pkg)
                    val stagedDir = if (relPath.isEmpty()) {
                        File(matchedBuild.projectDir, "build/npm/$slug")
                    } else {
                        File(matchedBuild.projectDir, "$relPath/build/npm/$slug")
                    }
                    val nestedIncludedBuilds = try {
                        val method = matchedBuild.javaClass.getMethod("getTarget")
                        val target = method.invoke(matchedBuild)
                        val gradleMethod = target?.javaClass?.getMethod("getGradle")
                        val nestedGradle = gradleMethod?.invoke(target) as? org.gradle.api.invocation.Gradle
                        nestedGradle?.includedBuilds.orEmpty()
                    } catch (_: Throwable) {
                        emptyList()
                    }
                    val delegatesKnodeToParent = matchedBuild.name != "knode" &&
                        File(matchedBuild.projectDir, "lib/knode/settings.gradle.kts").isFile &&
                        nestedIncludedBuilds.none { it.name == "knode" }
                    val taskPath = if (subprojectPath == ":") ":$TASK_PACKAGE_MODULE" else "$subprojectPath:$TASK_PACKAGE_MODULE"
                    siblingDirs[pkg] = stagedDir
                    resolvedPkgs.add(pkg)
                    if (!delegatesKnodeToParent) {
                        includedTaskRefs.add(matchedBuild.task(taskPath))
                    } else if (!File(stagedDir, "package.json").isFile) {
                        throw org.gradle.api.GradleException(
                            "Upstream npm package '$pkg' is not staged at $stagedDir. " +
                                "Run '$taskPath' in '${matchedBuild.projectDir}' first."
                        )
                    }
                }
            }

            if (siblingDirs.isNotEmpty() || includedTaskRefs.isNotEmpty()) {
                val siblingPathMap = siblingDirs.mapValues { (_, dir) -> dir.absolutePath }
                val siblingFiles = siblingDirs.values.toList()
                verifyTask.configure {
                    siblingPackageDirs.set(siblingPathMap)
                    siblingPackageInputDirs.setFrom(siblingFiles)
                    siblingTasks.forEach { dependsOn(it) }
                    includedTaskRefs.forEach { dependsOn(it) }
                }
            }
        }

        attachSiblings()
        if (!project.state.executed || project.rootProject.subprojects.any { !it.state.executed }) {
            project.gradle.projectsEvaluated {
                attachSiblings()
            }
        }
    }

    private inline fun <reified T : Task> registerOrConfigure(
        project: Project,
        name: String,
        noinline configureAction: T.() -> Unit
    ): TaskProvider<T> {
        val existing = project.tasks.findByName(name)
        return if (existing != null) {
            val typed = project.tasks.named(name, T::class.java)
            typed.configure(configureAction)
            typed
        } else {
            project.tasks.register(name, T::class.java, configureAction)
        }
    }
}
