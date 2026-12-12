package com.nexustools.knode.idea.generator

import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeProjectConfig
import com.nexustools.knode.idea.model.KNodeTargetBackend

/**
 * Generates clean Gradle build scripts (`settings.gradle.kts`, `build.gradle.kts`, and `gradle.properties`)
 * plus reusable `backends { ... }`, `modules { ... }`, and `extensions { ... }` DSL blocks for KNode projects.
 */
open class KNodeGradleScriptGenerator {
    /**
     * Renders `settings.gradle.kts` for [config].
     */
    open fun generateSettingsGradleKts(config: KNodeProjectConfig): String {
        val norm = config.normalized()
        val pluginManagementComposite = if (norm.useLocalCompositeKNode) {
            """
    fun realBuildDir(path: String): String = file(path).let { if (it.exists()) it.toPath().toRealPath().toString() else path }
    includeBuild(realBuildDir("${norm.localKNodePath}"))"""
        } else {
            ""
        }
        val compositeLine = if (norm.useLocalCompositeKNode) {
            """
fun realBuildDir(path: String): String = file(path).let { if (it.exists()) it.toPath().toRealPath().toString() else path }
includeBuild(realBuildDir("${norm.localKNodePath}"))
"""
        } else {
            ""
        }
        return """pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
        mavenCentral()
        mavenLocal()
    }$pluginManagementComposite
}

plugins {
    id("com.nexustools.knode.settings") version "${norm.knodeVersion}"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        mavenLocal()
    }
}

rootProject.name = "${norm.projectName}"
$compositeLine""".trimEnd() + "\n"
    }

    /**
     * Renders `gradle.properties` for [config], enabling Android companion synthesis when Android is active.
     */
    open fun generateGradleProperties(config: KNodeProjectConfig): String {
        val norm = config.normalized()
        val hasAndroid = KNodeTargetBackend.ANDROID in norm.selectedBackends
        val androidProps = if (hasAndroid) {
            """
# KNode Android Companion Wrapper Synthesis
knode.android.companion.enabled=true
knode.android.companion.appId=${norm.appId}
knode.android.companion.appName=${norm.appName}
knode.android.companion.minSdk=24
knode.android.companion.compileSdk=37
knode.android.companion.targetSdk=37
"""
        } else {
            ""
        }
        return """kotlin.code.style=official
org.gradle.jvmargs=-Xmx2048m
$androidProps""".trimStart()
    }

    /**
     * Renders a complete root `build.gradle.kts` configuring KNode multiplatform backends, modules,
     * extensions, and Jest testing.
     */
    open fun generateRootBuildGradleKts(config: KNodeProjectConfig): String {
        val norm = config.normalized()
        val hasAndroid = KNodeTargetBackend.ANDROID in norm.selectedBackends
        val androidPluginLine = if (hasAndroid) {
            "\n    id(\"com.android.kotlin.multiplatform.library\") version \"9.5.3\""
        } else {
            ""
        }
        val backendsBlock = renderBackendsBlock(norm.selectedBackends, indent = "    ")
        val modulesBlock = renderModulesBlock(
            modules = norm.selectedModules,
            lazyLoadModules = norm.lazyLoadModules,
            indent = "    "
        )
        val extensionsBlock = renderExtensionsBlock(norm.selectedExtensions, indent = "    ")

        return """plugins {
    kotlin("multiplatform") version "2.5.0"$androidPluginLine
    id("com.nexustools.knode") version "${norm.knodeVersion}"
}

group = "${norm.packageName}"
version = "${norm.appVersion}"

knode {
    knodeVersion = "${norm.knodeVersion}"

    app {
        appId = "${norm.appId}"
        appName = "${norm.appName}"
        appVersion = "${norm.appVersion}"
        baseName = "${norm.baseName}"
    }

$backendsBlock

$modulesBlock
${if (extensionsBlock.isNotEmpty()) "\n$extensionsBlock\n" else ""}
    testing {
        enabled = true
        forbidLegacyJUnit = true
    }
}
"""
    }

    /**
     * Renders the `backends { ... }` DSL block for [backends].
     */
    open fun renderBackendsBlock(
        backends: Set<KNodeTargetBackend>,
        indent: String = "    "
    ): String {
        val ordered = KNodeTargetBackend.values().filter { it in backends }
        val innerIndent = "$indent    "
        val body = if (ordered.isEmpty()) {
            "${innerIndent}jvm()"
        } else {
            ordered.joinToString("\n") { "${innerIndent}${it.gradleDslCall}" }
        }
        return """${indent}backends {
$body
${indent}}"""
    }

    /**
     * Renders the `modules { ... }` DSL block for [modules] and [lazyLoadModules].
     */
    open fun renderModulesBlock(
        modules: Set<String>,
        lazyLoadModules: Boolean = false,
        indent: String = "    "
    ): String {
        val innerIndent = "$indent    "
        val lines = mutableListOf<String>()
        lines.add("${innerIndent}lazyLoadModules = $lazyLoadModules")
        for (mod in modules.sorted()) {
            lines.add("${innerIndent}${formatModuleDslCall(mod)}")
        }
        return """${indent}modules {
${lines.joinToString("\n")}
${indent}}"""
    }

    /**
     * Renders the `extensions { ... }` DSL block for [extensions], or empty string if none are selected.
     */
    open fun renderExtensionsBlock(
        extensions: Set<KNodeExtensionModule>,
        indent: String = "    "
    ): String {
        if (extensions.isEmpty()) return ""
        val expanded = KNodeExtensionModule.expandDependencies(extensions)
        val ordered = KNodeExtensionModule.values().filter { it in expanded }
        val innerIndent = "$indent    "
        val body = ordered.joinToString("\n") { "${innerIndent}${it.gradleDslCall}" }
        return """${indent}extensions {
$body
${indent}}"""
    }

    protected open fun formatModuleDslCall(rawName: String): String {
        val cleaned = rawName.trim().removePrefix("node:")
        return when (cleaned) {
            "string_decoder", "string-decoder" -> "stringDecoder()"
            "child_process", "child-process" -> "childProcess()"
            "worker_threads", "worker-threads" -> "workerThreads()"
            "perf_hooks", "perf-hooks" -> "perfHooks()"
            "async_hooks", "async-hooks" -> "asyncHooks()"
            "diagnostics_channel", "diagnostics-channel" -> "diagnosticsChannel()"
            "stream/web" -> "webstreams()"
            "websocket" -> "webSocket()"
            else -> "$cleaned()"
        }
    }
}
