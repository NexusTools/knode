package com.nexustools.knode.npm.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Packages compiled Kotlin/JS `dist/` outputs, clean `package.json`, `README.md`, `LICENSE`,
 * and any extra files into `build/npm/<sanitizedName>/`.
 */
abstract class KNodePackageNpmModuleTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val distInputDir: DirectoryProperty

    @get:Input
    abstract val packageName: Property<String>

    @get:Input
    abstract val packageVersion: Property<String>

    @get:Input
    abstract val packageDescription: Property<String>

    @get:Input
    abstract val license: Property<String>

    @get:Input
    abstract val author: Property<String>

    @get:Input
    abstract val homepage: Property<String>

    @get:Input
    abstract val repositoryUrl: Property<String>

    @get:Input
    abstract val keywords: ListProperty<String>

    @get:Input
    abstract val publishAccess: Property<String>

    @get:Input
    abstract val registryUrl: Property<String>

    @get:Input
    abstract val enginesNode: Property<String>

    @get:Input
    abstract val moduleFormat: Property<KNodeNpmModuleFormat>

    @get:Input
    abstract val dependencies: MapProperty<String, String>

    @get:Input
    abstract val optionalDependencies: MapProperty<String, String>

    @get:Input
    abstract val peerDependencies: MapProperty<String, String>

    @get:Input
    abstract val customExports: MapProperty<String, KNodeNpmExportSpec>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val readmeFile: RegularFileProperty

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val licenseFile: RegularFileProperty

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val extraSourceFiles: ConfigurableFileCollection

    @get:Input
    abstract val extraFileTargetPaths: MapProperty<String, String>

    @get:Input
    abstract val bin: MapProperty<String, String>

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val extraDirectoryRoots: ConfigurableFileCollection

    @get:Input
    abstract val extraDirectoryTargetPaths: MapProperty<String, String>

    @get:OutputDirectory
    abstract val outputPackageDir: DirectoryProperty

    @TaskAction
    open fun packageModule() {
        val distSource = distInputDir.get().asFile
        if (!distSource.isDirectory) {
            throw GradleException("Missing compiled dist directory: ${distSource.absolutePath}")
        }
        val pkgName = packageName.get().trim()
        if (pkgName.isEmpty()) {
            throw GradleException("knodeNpm.packageName must not be blank.")
        }
        val deps = dependencies.getOrElse(emptyMap())
        val optDeps = optionalDependencies.getOrElse(emptyMap())
        val peerDeps = peerDependencies.getOrElse(emptyMap())
        validateNoMonolithicKNodeDependency(deps, optDeps, peerDeps)

        val pkgOut = outputPackageDir.get().asFile
        if (pkgOut.exists()) {
            pkgOut.deleteRecursively()
        }
        pkgOut.mkdirs()

        val distOut = File(pkgOut, "dist")
        distSource.copyRecursively(distOut, overwrite = true)

        val filesEntries = linkedSetOf("dist")
        val readme = readmeFile.orNull?.asFile
        if (readme != null && readme.isFile) {
            readme.copyTo(File(pkgOut, "README.md"), overwrite = true)
            filesEntries.add("README.md")
        }
        val licenseSrc = licenseFile.orNull?.asFile
        if (licenseSrc != null && licenseSrc.isFile) {
            licenseSrc.copyTo(File(pkgOut, "LICENSE"), overwrite = true)
            filesEntries.add("LICENSE")
        }

        val targetPathMap = extraFileTargetPaths.getOrElse(emptyMap())
        val normalizedRoot = pkgOut.canonicalFile.toPath()
        for (srcFile in extraSourceFiles.files) {
            if (!srcFile.isFile) continue
            val relDest = targetPathMap[srcFile.absolutePath] ?: srcFile.name
            val cleanRel = relDest.trim().trimStart('/', '\\')
            if (cleanRel.isEmpty()) continue
            val destFile = File(pkgOut, cleanRel)
            if (!destFile.canonicalFile.toPath().startsWith(normalizedRoot)) {
                throw GradleException("extraFiles target escapes package directory: '$relDest'")
            }
            destFile.parentFile?.mkdirs()
            srcFile.copyTo(destFile, overwrite = true)
            filesEntries.add(cleanRel.replace('\\', '/'))
        }

        val dirTargetPathMap = extraDirectoryTargetPaths.getOrElse(emptyMap())
        for (srcDir in extraDirectoryRoots.files) {
            if (!srcDir.isDirectory) continue
            val relDest = dirTargetPathMap[srcDir.absolutePath] ?: srcDir.name
            val cleanRel = relDest.trim().trimStart('/', '\\').trimEnd('/', '\\')
            if (cleanRel.isEmpty()) continue
            val destDir = File(pkgOut, cleanRel)
            if (!destDir.canonicalFile.toPath().startsWith(normalizedRoot)) {
                throw GradleException("extraDirectories target escapes package directory: '$relDest'")
            }
            destDir.mkdirs()
            val normalizedSrc = srcDir.canonicalFile.toPath()
            srcDir.walkTopDown().forEach { entry ->
                if (!entry.isFile) return@forEach
                val relEntry = normalizedSrc.relativize(entry.canonicalFile.toPath()).toString()
                val destEntry = File(destDir, relEntry)
                if (!destEntry.canonicalFile.toPath().startsWith(normalizedRoot)) {
                    throw GradleException("extraDirectories entry escapes package directory: '$relDest/$relEntry'")
                }
                destEntry.parentFile?.mkdirs()
                entry.copyTo(destEntry, overwrite = true)
            }
            filesEntries.add(cleanRel.replace('\\', '/'))
        }

        val packageJson = renderPackageJson(
            packageName = pkgName,
            packageVersion = packageVersion.get().trim().ifEmpty { "1.0.0" },
            description = packageDescription.getOrElse(""),
            license = license.getOrElse("MIT"),
            author = author.getOrElse("NexusTools"),
            homepage = homepage.getOrElse(""),
            repositoryUrl = repositoryUrl.getOrElse(""),
            keywords = keywords.getOrElse(emptyList()),
            publishAccess = publishAccess.getOrElse("public"),
            registryUrl = registryUrl.getOrElse(""),
            enginesNode = enginesNode.getOrElse(">=20.0.0"),
            moduleFormat = moduleFormat.getOrElse(KNodeNpmModuleFormat.ESM),
            dependencies = deps,
            optionalDependencies = optDeps,
            peerDependencies = peerDeps,
            customExports = customExports.getOrElse(emptyMap()),
            filesEntries = filesEntries.toList(),
            bin = bin.getOrElse(emptyMap())
        )
        File(pkgOut, "package.json").writeText(packageJson + "\n", Charsets.UTF_8)
    }

    companion object {
        const val FORBIDDEN_MONOLITHIC_KNODE_PACKAGE = "@nexustools/knode"

        fun validateNoMonolithicKNodeDependency(
            dependencies: Map<String, String>,
            optionalDependencies: Map<String, String>,
            peerDependencies: Map<String, String>
        ) {
            val allKeys = dependencies.keys + optionalDependencies.keys + peerDependencies.keys
            if (FORBIDDEN_MONOLITHIC_KNODE_PACKAGE in allKeys) {
                throw GradleException(
                    "Packaged npm module must NOT depend on '$FORBIDDEN_MONOLITHIC_KNODE_PACKAGE'; " +
                        "use selective Node.js runtime registration and externalModulePackages instead."
                )
            }
        }

        fun renderPackageJson(
            packageName: String,
            packageVersion: String,
            description: String,
            license: String,
            author: String,
            homepage: String,
            repositoryUrl: String,
            keywords: List<String>,
            publishAccess: String,
            registryUrl: String,
            enginesNode: String,
            moduleFormat: KNodeNpmModuleFormat,
            dependencies: Map<String, String>,
            optionalDependencies: Map<String, String>,
            peerDependencies: Map<String, String>,
            customExports: Map<String, KNodeNpmExportSpec>,
            filesEntries: List<String> = listOf("dist"),
            bin: Map<String, String> = emptyMap()
        ): String {
            val isEsm = moduleFormat == KNodeNpmModuleFormat.ESM
            val mainEntry = if (isEsm) "./dist/index.mjs" else "./dist/index.js"
            val typesEntry = "./dist/index.d.ts"

            val root = linkedMapOf<String, Any?>()
            root["name"] = packageName
            root["version"] = packageVersion
            if (description.isNotBlank()) root["description"] = description.trim()
            root["type"] = if (isEsm) "module" else "commonjs"
            root["main"] = mainEntry
            if (isEsm) root["module"] = mainEntry
            root["types"] = typesEntry

            val exportsObj = linkedMapOf<String, Any?>()
            val defaultRootExport = linkedMapOf<String, Any?>(
                "types" to typesEntry,
                (if (isEsm) "import" else "require") to mainEntry,
                "default" to mainEntry
            )
            exportsObj["."] = defaultRootExport
            for ((rawKey, spec) in customExports) {
                val key = rawKey.trim().ifEmpty { spec.subpath.trim() }.ifEmpty { "." }
                val entry = linkedMapOf<String, Any?>()
                if (!spec.typesPath.isNullOrBlank()) {
                    entry["types"] = spec.typesPath
                }
                entry[if (isEsm) "import" else "require"] = spec.importPath
                entry["default"] = spec.importPath
                exportsObj[key] = entry
            }
            root["exports"] = exportsObj
            if (bin.isNotEmpty()) {
                root["bin"] = bin
            }
            root["files"] = filesEntries

            if (keywords.isNotEmpty()) root["keywords"] = keywords
            if (author.isNotBlank()) root["author"] = author.trim()
            if (license.isNotBlank()) root["license"] = license.trim()
            if (homepage.isNotBlank()) root["homepage"] = homepage.trim()
            if (repositoryUrl.isNotBlank()) {
                root["repository"] = linkedMapOf(
                    "type" to "git",
                    "url" to repositoryUrl.trim()
                )
            }
            if (enginesNode.isNotBlank()) {
                root["engines"] = linkedMapOf("node" to enginesNode.trim())
            }
            if (publishAccess.isNotBlank() || registryUrl.isNotBlank()) {
                val pubCfg = linkedMapOf<String, Any?>()
                if (publishAccess.isNotBlank()) pubCfg["access"] = publishAccess.trim()
                if (registryUrl.isNotBlank()) pubCfg["registry"] = registryUrl.trim()
                root["publishConfig"] = pubCfg
            }
            if (dependencies.isNotEmpty()) root["dependencies"] = dependencies
            if (optionalDependencies.isNotEmpty()) root["optionalDependencies"] = optionalDependencies
            if (peerDependencies.isNotEmpty()) root["peerDependencies"] = peerDependencies

            return KNodeNpmJsonWriter.writeValue(root)
        }
    }
}
