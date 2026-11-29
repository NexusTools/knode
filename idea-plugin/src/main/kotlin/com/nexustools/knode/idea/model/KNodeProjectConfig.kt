package com.nexustools.knode.idea.model

/**
 * Immutable project configuration shared across the KNode IDE wizard, target manager dialog,
 * Gradle script generator, and starter source generator.
 */
open class KNodeProjectConfig(
    open val projectName: String = "KNodeApp",
    open val appId: String = "com.example.knodeapp",
    open val appName: String = "KNode App",
    open val appVersion: String = "1.0.0",
    open val baseName: String = "knodeApp",
    open val packageName: String = appId,
    open val knodeVersion: String = "0.1.0-SNAPSHOT",
    open val templateType: KNodeProjectTemplateType = KNodeProjectTemplateType.MULTIPLATFORM_SERVER,
    open val selectedBackends: Set<KNodeTargetBackend> = KNodeTargetBackend.serverDefaults(),
    open val selectedModules: Set<String> = linkedSetOf("fs", "path", "os"),
    open val selectedExtensions: Set<KNodeExtensionModule> = emptySet(),
    open val lazyLoadModules: Boolean = false,
    open val useLocalCompositeKNode: Boolean = false,
    open val localKNodePath: String = "lib/knode"
) {
    /**
     * Returns a copy with validated/normalized package and binary names plus expanded extension dependencies.
     */
    open fun normalized(): KNodeProjectConfig {
        val cleanName = projectName.trim().ifEmpty { "KNodeApp" }
        val cleanPackage = sanitizePackageName(packageName.ifBlank { appId })
        val cleanAppId = appId.trim().ifEmpty { cleanPackage }
        val cleanBaseName = sanitizeIdentifier(baseName.ifBlank { cleanName.lowercase() })
        val expandedExtensions = KNodeExtensionModule.expandDependencies(selectedExtensions)
        val backends = if (selectedBackends.isEmpty()) {
            templateType.defaultTargets
        } else {
            selectedBackends.toCollection(linkedSetOf())
        }
        return KNodeProjectConfig(
            projectName = cleanName,
            appId = cleanAppId,
            appName = appName.trim().ifEmpty { cleanName },
            appVersion = appVersion.trim().ifEmpty { "1.0.0" },
            baseName = cleanBaseName,
            packageName = cleanPackage,
            knodeVersion = knodeVersion.trim().ifEmpty { "0.1.0-SNAPSHOT" },
            templateType = templateType,
            selectedBackends = backends,
            selectedModules = selectedModules.map { it.trim() }.filter { it.isNotEmpty() }.toCollection(linkedSetOf()),
            selectedExtensions = expandedExtensions,
            lazyLoadModules = lazyLoadModules,
            useLocalCompositeKNode = useLocalCompositeKNode,
            localKNodePath = localKNodePath.trim().ifEmpty { "lib/knode" }
        )
    }

    /**
     * Produces human-readable validation errors for wizard/dialog forms, or an empty list if valid.
     */
    open fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (projectName.isBlank()) {
            errors.add("Project name must not be blank.")
        }
        if (appId.isBlank() || !appId.contains('.')) {
            errors.add("Application ID must be a reverse-domain identifier (e.g. com.example.app).")
        }
        if (selectedBackends.isEmpty()) {
            errors.add("Select at least one target backend.")
        }
        if (baseName.isBlank()) {
            errors.add("Native executable baseName must not be blank.")
        }
        return errors
    }

    companion object {
        fun sanitizePackageName(raw: String): String {
            val cleaned = raw.trim()
                .lowercase()
                .split('.')
                .map { segment -> segment.replace(Regex("[^a-z0-9_]"), "") }
                .filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return "com.example.knodeapp"
            return cleaned.joinToString(".") { seg ->
                if (seg.first().isDigit()) "pkg$seg" else seg
            }
        }

        fun sanitizeIdentifier(raw: String): String {
            val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9_]"), "")
            if (cleaned.isEmpty()) return "knodeApp"
            return if (cleaned.first().isDigit()) "app$cleaned" else cleaned
        }
    }
}
