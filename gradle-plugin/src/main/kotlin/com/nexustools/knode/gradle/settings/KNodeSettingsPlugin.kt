package com.nexustools.knode.gradle.settings

import org.gradle.api.Plugin
import org.gradle.api.initialization.Settings
import org.gradle.api.invocation.Gradle
import java.io.File
import java.util.Properties

/**
 * Gradle Settings plugin (`com.nexustools.knode.settings`) providing composite build protection
 * (`gradle.parent == null`) and optional Android companion wrapper synthesis for multiplatform
 * KNode consumer repositories.
 *
 * Open by design so framework settings plugins (such as `GenericUiSettingsPlugin`) can extend it
 * without duplicating composite-build guards or wrapper synthesis logic.
 */
open class KNodeSettingsPlugin : Plugin<Settings> {
    override fun apply(settings: Settings) {
        if (isCompositeChildBuild(settings.gradle)) {
            onCompositeChildBuildSkipped(settings)
            return
        }
        onRootSettingsConfigured(settings)
    }

    /**
     * Returns `true` when [gradle] is executing inside a nested `includeBuild(...)` child build.
     */
    open fun isCompositeChildBuild(gradle: Gradle): Boolean =
        gradle.parent != null

    /**
     * Hook invoked when nested composite build protection short-circuits synthesis.
     */
    protected open fun onCompositeChildBuildSkipped(settings: Settings) {
        // Composite child builds (e.g. included lib/knode or lib/GenericUI) must never re-synthesize
        // parent Android wrapper modules or re-include sibling builds.
    }

    /**
     * Root settings entry hook inspecting `knode.android.companion.*` properties or subclass overrides
     * to synthesize and include an Android application companion project safely.
     */
    protected open fun onRootSettingsConfigured(settings: Settings) {
        val propsFile = File(settings.rootDir, "gradle.properties")
        val props = Properties()
        if (propsFile.isFile) {
            propsFile.inputStream().use { props.load(it) }
        }
        val companionEnabled = props.getProperty(PROP_ANDROID_COMPANION_ENABLED)?.trim()
            ?.equals("true", ignoreCase = true) == true
        if (!companionEnabled) {
            return
        }
        val appId = props.getProperty(PROP_ANDROID_COMPANION_APP_ID)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "com.example.knodeapp"
        val appName = props.getProperty(PROP_ANDROID_COMPANION_APP_NAME)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: settings.rootProject.name
        val minSdk = props.getProperty(PROP_ANDROID_COMPANION_MIN_SDK)?.trim()?.toIntOrNull() ?: 24
        val compileSdk = props.getProperty(PROP_ANDROID_COMPANION_COMPILE_SDK)?.trim()?.toIntOrNull() ?: 37
        val targetSdk = props.getProperty(PROP_ANDROID_COMPANION_TARGET_SDK)?.trim()?.toIntOrNull() ?: compileSdk
        val targetProjectPath = props.getProperty(PROP_ANDROID_COMPANION_TARGET_PROJECT)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: ":"

        synthesizeAndIncludeAndroidCompanion(
            settings = settings,
            companionProjectName = DEFAULT_ANDROID_COMPANION_NAME,
            targetKmpProjectPath = targetProjectPath,
            applicationId = appId,
            applicationName = appName,
            minSdk = minSdk,
            compileSdk = compileSdk,
            targetSdk = targetSdk
        )
    }

    /**
     * Synthesizes a companion Android application wrapper under `.knode/android-app` and includes
     * `:<companionProjectName>` in [settings] (only when not a nested composite build).
     */
    open fun synthesizeAndIncludeAndroidCompanion(
        settings: Settings,
        companionProjectName: String = DEFAULT_ANDROID_COMPANION_NAME,
        targetKmpProjectPath: String = ":",
        applicationId: String,
        applicationName: String,
        minSdk: Int = 24,
        compileSdk: Int = 37,
        targetSdk: Int = compileSdk
    ) {
        if (isCompositeChildBuild(settings.gradle)) {
            return
        }
        val companionDir = File(settings.rootDir, ".knode/$companionProjectName")
        val mainDir = File(companionDir, "src/main")
        mainDir.mkdirs()

        val buildFile = File(companionDir, "build.gradle.kts")
        val buildContent = renderAndroidCompanionBuildScript(
            targetKmpProjectPath = targetKmpProjectPath,
            applicationId = applicationId,
            minSdk = minSdk,
            compileSdk = compileSdk,
            targetSdk = targetSdk
        )
        writeIfChanged(buildFile, buildContent)

        val manifestFile = File(mainDir, "AndroidManifest.xml")
        val manifestContent = renderAndroidCompanionManifest(
            applicationId = applicationId,
            applicationName = applicationName
        )
        writeIfChanged(manifestFile, manifestContent)

        val includePath = ":$companionProjectName"
        settings.include(includePath)
        settings.project(includePath).projectDir = companionDir
    }

    /**
     * Renders `build.gradle.kts` content for the synthesized Android companion application wrapper.
     */
    open fun renderAndroidCompanionBuildScript(
        targetKmpProjectPath: String,
        applicationId: String,
        minSdk: Int,
        compileSdk: Int,
        targetSdk: Int
    ): String {
        val depExpr = if (targetKmpProjectPath == ":") {
            "project(\":\")"
        } else {
            "project(\"$targetKmpProjectPath\")"
        }
        return """plugins {
    id("com.android.application")
}

android {
    namespace = "$applicationId.companion"
    compileSdk = $compileSdk

    defaultConfig {
        applicationId = "$applicationId"
        minSdk = $minSdk
        targetSdk = $targetSdk
        versionCode = 1
        versionName = "1.0.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation($depExpr)
}
"""
    }

    /**
     * Renders a minimal `AndroidManifest.xml` for the synthesized companion wrapper.
     */
    open fun renderAndroidCompanionManifest(
        applicationId: String,
        applicationName: String
    ): String = """<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application
        android:label="$applicationName"
        android:allowBackup="true">
    </application>
</manifest>
"""

    protected fun writeIfChanged(file: File, content: String) {
        file.parentFile?.mkdirs()
        if (!file.isFile || file.readText(Charsets.UTF_8) != content) {
            file.writeText(content, Charsets.UTF_8)
        }
    }

    companion object {
        const val DEFAULT_ANDROID_COMPANION_NAME = "androidApp"
        const val PROP_ANDROID_COMPANION_ENABLED = "knode.android.companion.enabled"
        const val PROP_ANDROID_COMPANION_APP_ID = "knode.android.companion.appId"
        const val PROP_ANDROID_COMPANION_APP_NAME = "knode.android.companion.appName"
        const val PROP_ANDROID_COMPANION_MIN_SDK = "knode.android.companion.minSdk"
        const val PROP_ANDROID_COMPANION_COMPILE_SDK = "knode.android.companion.compileSdk"
        const val PROP_ANDROID_COMPANION_TARGET_SDK = "knode.android.companion.targetSdk"
        const val PROP_ANDROID_COMPANION_TARGET_PROJECT = "knode.android.companion.targetProject"
    }
}
