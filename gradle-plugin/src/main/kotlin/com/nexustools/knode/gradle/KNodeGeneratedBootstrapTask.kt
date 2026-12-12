package com.nexustools.knode.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Generates `KNodeGeneratedBootstrap.kt` per active target source set:
 *
 * - When [lazyLoadModules] is `false` (default for consumer applications), sets
 *   `KNodeModuleRegistry.lazyDynamicLoadingEnabled = false` and registers explicit
 *   `KNodeModuleRegistry.registerProvider(...)` calls ONLY for the opted-in modules.
 * - When [lazyLoadModules] is `true` (NJS NodeJS mode), sets
 *   `KNodeModuleRegistry.lazyDynamicLoadingEnabled = true` and omits static `KNode<Mod>ModuleProvider`
 *   registrations so dynamic `knode-mod-*` shared libraries load on demand at `require(...)` time.
 */
abstract class KNodeGeneratedBootstrapTask : DefaultTask() {
    @get:Input
    abstract val targetScopes: ListProperty<String>

    @get:Input
    abstract val generatedPackageName: Property<String>

    @get:Input
    abstract val lazyLoadModules: Property<Boolean>

    @get:Input
    abstract val desktopJvmEnabled: Property<Boolean>

    @get:Input
    abstract val enabledModuleNames: ListProperty<String>

    @get:Input
    abstract val providerCallsByScope: MapProperty<String, List<String>>

    @get:Input
    abstract val generatedExtraSourcesByScope: MapProperty<String, Map<String, String>>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    open fun generateBootstraps() {
        val rootOutDir = outputDir.get().asFile
        val pkgName = generatedPackageName.get()
        val lazy = lazyLoadModules.getOrElse(false)
        val useDesktopJvm = desktopJvmEnabled.getOrElse(false)
        val modules = enabledModuleNames.getOrElse(emptyList())
            .map { KNodeBuiltinModuleDescriptor.requireByName(it) }
        val callsMap = providerCallsByScope.getOrElse(emptyMap())
        val extraSourcesMap = generatedExtraSourcesByScope.getOrElse(emptyMap())

        for (scopeId in targetScopes.getOrElse(emptyList())) {
            val scope = KNodeTargetScope.parse(scopeId)
            val scopeRootDir = File(rootOutDir, scope.id)
            val scopeDir = File(scopeRootDir, pkgName.replace('.', '/'))
            scopeDir.mkdirs()
            val outFile = File(scopeDir, GENERATED_FILE_NAME)
            val source = renderBootstrapSource(
                targetScope = scope,
                generatedPackageName = pkgName,
                lazyLoadModules = lazy,
                effectiveModules = modules,
                extensionInstallerCalls = callsMap[scope.id].orEmpty(),
                desktopJvmEnabled = useDesktopJvm
            )
            if (!outFile.isFile || outFile.readText(Charsets.UTF_8) != source) {
                outFile.writeText(source, Charsets.UTF_8)
            }

            val normalizedScopeRoot = scopeRootDir.canonicalFile.toPath()
            for ((relativePath, content) in extraSourcesMap[scope.id].orEmpty()) {
                val cleanRelative = relativePath.trim().trimStart('/', '\\')
                if (cleanRelative.isEmpty()) continue
                val extraFile = File(scopeRootDir, cleanRelative)
                val normalizedExtra = extraFile.canonicalFile.toPath()
                if (!normalizedExtra.startsWith(normalizedScopeRoot)) {
                    throw IllegalArgumentException(
                        "Generated source relativePath escapes scope output directory: '$relativePath'"
                    )
                }
                extraFile.parentFile?.mkdirs()
                if (!extraFile.isFile || extraFile.readText(Charsets.UTF_8) != content) {
                    extraFile.writeText(content, Charsets.UTF_8)
                }
            }
        }
    }

    companion object {
        const val GENERATED_FILE_NAME = "KNodeGeneratedBootstrap.kt"

        /**
         * Renders the exact Kotlin source for `KNodeGeneratedBootstrap.kt` targeting [targetScope].
         */
        fun renderBootstrapSource(
            targetScope: KNodeTargetScope,
            generatedPackageName: String,
            lazyLoadModules: Boolean,
            effectiveModules: List<KNodeBuiltinModuleDescriptor>,
            extensionInstallerCalls: List<String> = emptyList(),
            desktopJvmEnabled: Boolean = false
        ): String {
            val pkg = generatedPackageName.trim().ifEmpty { "com.nexustools.knode.generated" }
            val lines = mutableListOf<String>()
            lines.add("package $pkg")
            lines.add("")
            if (targetScope == KNodeTargetScope.ANDROID) {
                lines.add("import android.content.Context")
            }
            lines.add("import com.nexustools.knode.loop.KNodeEventLoop")
            lines.add("import com.nexustools.knode.runtime.KNodeModuleRegistry")
            lines.add("")
            lines.add("/**")
            lines.add(" * Auto-generated KNode runtime bootstrap for target scope '${targetScope.id}'.")
            lines.add(" */")
            lines.add("object KNodeGeneratedBootstrap {")
            lines.add("    const val LAZY_DYNAMIC_LOADING: Boolean = $lazyLoadModules")
            lines.add("")

            val signature = if (targetScope == KNodeTargetScope.ANDROID) {
                "    fun install(context: Context, eventLoop: KNodeEventLoop = KNodeEventLoop.default) {"
            } else {
                "    fun install(eventLoop: KNodeEventLoop = KNodeEventLoop.default) {"
            }
            lines.add(signature)
            lines.add("        KNodeModuleRegistry.lazyDynamicLoadingEnabled = $lazyLoadModules")

            val runtimeCall = runtimeInstallerStatement(
                targetScope = targetScope,
                lazyLoadModules = lazyLoadModules,
                desktopJvmEnabled = desktopJvmEnabled
            )
            for (stmt in runtimeCall) {
                lines.add("        $stmt")
            }

            if (!lazyLoadModules && supportsProviderRegistration(targetScope)) {
                for (descriptor in effectiveModules.distinct()) {
                    lines.add("        KNodeModuleRegistry.registerProvider(${descriptor.providerFqn})")
                }
            }

            for (extCall in extensionInstallerCalls.distinct()) {
                val trimmed = extCall.trim()
                if (trimmed.isNotEmpty()) {
                    lines.add("        $trimmed")
                }
            }

            lines.add("    }")
            lines.add("}")
            lines.add("")
            return lines.joinToString("\n")
        }

        private fun runtimeInstallerStatement(
            targetScope: KNodeTargetScope,
            lazyLoadModules: Boolean,
            desktopJvmEnabled: Boolean
        ): List<String> = when (targetScope) {
            KNodeTargetScope.WINDOWS -> listOf(
                "com.nexustools.knode.desktop.windows.Win32DesktopRuntime.install(eventLoop, lazyDynamicLoading = $lazyLoadModules)"
            )
            KNodeTargetScope.MACOS -> listOf(
                "com.nexustools.knode.desktop.macos.MacosDesktopRuntime.install(eventLoop, lazyDynamicLoading = $lazyLoadModules)"
            )
            KNodeTargetScope.LINUX -> listOf(
                "com.nexustools.knode.desktop.linux.LinuxDesktopRuntime.install(eventLoop, lazyDynamicLoading = $lazyLoadModules)"
            )
            KNodeTargetScope.JVM -> if (desktopJvmEnabled) {
                listOf(
                    "com.nexustools.knode.jvm.KNodeJvmRuntime.install(eventLoop, lazyDynamicLoading = $lazyLoadModules)",
                    "com.nexustools.knode.desktop.jvm.JvmDesktopRuntime.install(eventLoop, lazyDynamicLoading = $lazyLoadModules)"
                )
            } else {
                listOf(
                    "com.nexustools.knode.jvm.KNodeJvmRuntime.install(eventLoop, lazyDynamicLoading = $lazyLoadModules)"
                )
            }
            KNodeTargetScope.ANDROID -> listOf(
                "com.nexustools.knode.mobile.android.KNodeAndroidRuntime.init(context, eventLoop = eventLoop, lazyDynamicLoading = $lazyLoadModules)"
            )
            KNodeTargetScope.IOS,
            KNodeTargetScope.IPADOS,
            KNodeTargetScope.IOS_COMMON -> listOf(
                "com.nexustools.knode.mobile.ios.KNodeIosRuntime.install(eventLoop = eventLoop, lazyDynamicLoading = $lazyLoadModules)"
            )
            KNodeTargetScope.APPLE_COMMON -> listOf(
                "com.nexustools.knode.apple.AppleRuntime.install(eventLoop = eventLoop, lazyDynamicLoading = $lazyLoadModules)"
            )
            KNodeTargetScope.WEB -> listOf(
                "com.nexustools.knode.web.KNodeWebRuntime.install(eventLoop)"
            )
            KNodeTargetScope.NODEJS -> listOf(
                "com.nexustools.knode.nodejs.KNodeNodeJsRuntime.install(eventLoop)"
            )
            else -> emptyList()
        }

        private fun supportsProviderRegistration(scope: KNodeTargetScope): Boolean =
            scope != KNodeTargetScope.WEB && scope != KNodeTargetScope.NODEJS
    }
}
