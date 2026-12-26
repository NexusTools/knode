package com.nexustools.knode.npm.gradle

import java.io.File

/**
 * Gradle DSL configuration for packaging, verifying, packing, and publishing a KNode
 * Kotlin/JS module as an independent npm package (`knodeNpm { ... }` or `knode { npmPackage { ... } }`).
 */
open class KNodeNpmPackageConfig {
    @Suppress("PropertyName")
    val ESM: KNodeNpmModuleFormat = KNodeNpmModuleFormat.ESM

    @Suppress("PropertyName")
    val COMMONJS: KNodeNpmModuleFormat = KNodeNpmModuleFormat.COMMONJS

    open var enabled: Boolean = true
    open var packageName: String = ""
    open var packageVersion: String = "1.0.0"
    open var description: String = ""
    open var license: String = "MIT"
    open var author: String = "NexusTools"
    open var homepage: String = ""
    open var repositoryUrl: String = ""
    open var keywords: MutableList<String> = mutableListOf()
    open var publishAccess: String = "public"
    open var publishTag: String = "latest"
    open var registryUrl: String = ""
    open var enginesNode: String = ">=20.0.0"
    open var moduleFormat: KNodeNpmModuleFormat = KNodeNpmModuleFormat.ESM
    open var jsTargetName: String = ""
    open var autoInstallKNodeRuntime: Boolean = true
    open var requiredNodeBuiltins: MutableList<String> = mutableListOf()
    open var dependencies: MutableMap<String, String> = linkedMapOf()
    open var optionalDependencies: MutableMap<String, String> = linkedMapOf()
    open var peerDependencies: MutableMap<String, String> = linkedMapOf()
    open var externalModulePackages: MutableMap<String, String> = linkedMapOf()
    open var exports: MutableMap<String, KNodeNpmExportSpec> = linkedMapOf()
    open var readmeFile: File? = null
    open var licenseFile: File? = null
    open var extraFiles: MutableMap<String, File> = linkedMapOf()
    open var bin: MutableMap<String, String> = linkedMapOf()
    open var extraDirectories: MutableMap<String, File> = linkedMapOf()
    open var defaultExportSymbol: String = ""
    open var typeCheckConsumerSnippet: String? = null
    open var smokeTestScript: String? = null
    open var bootstrapPreloadCalls: MutableList<String> = mutableListOf()
    open var restParameterMethods: MutableMap<String, List<String>> = linkedMapOf()

    /**
     * Convenience helper registering a subpath export entry in [exports].
     */
    open fun export(subpath: String, importPath: String, typesPath: String? = null) {
        val cleanKey = subpath.trim().ifEmpty { "." }
        exports[cleanKey] = KNodeNpmExportSpec(
            subpath = cleanKey,
            importPath = importPath,
            typesPath = typesPath
        )
    }

    /**
     * Returns a filesystem-safe directory/module slug derived from [packageName] or [fallbackName].
     */
    open fun sanitizedPackageSlug(fallbackName: String = "knode-npm-package"): String =
        sanitizeModuleName(packageName.trim().ifEmpty { fallbackName })

    companion object {
        fun sanitizeModuleName(rawName: String): String {
            val cleaned = rawName.trim()
                .removePrefix("@")
                .replace('/', '-')
                .replace(Regex("[^A-Za-z0-9._-]"), "-")
                .trim('-')
            return cleaned.ifEmpty { "knode-npm-package" }
        }
    }
}
