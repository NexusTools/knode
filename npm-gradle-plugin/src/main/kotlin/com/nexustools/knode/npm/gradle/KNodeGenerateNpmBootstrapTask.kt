package com.nexustools.knode.npm.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Generates `KNodeNpmSelectiveBootstrap.kt` registering ONLY [NodeJsProcessBackend],
 * [NodeJsEventLoopHook], and the explicit [requiredNodeBuiltins] factories in [KNodeModuleRegistry]
 * so Kotlin/JS production DCE strips all unused KNode built-in modules.
 */
abstract class KNodeGenerateNpmBootstrapTask : DefaultTask() {
    @get:Input
    abstract val autoInstallKNodeRuntime: Property<Boolean>

    @get:Input
    abstract val bootstrapPackage: Property<String>

    @get:Input
    abstract val requiredNodeBuiltins: ListProperty<String>

    @get:Input
    abstract val bootstrapPreloadCalls: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    open fun generateBootstrap() {
        val rootDir = outputDir.get().asFile
        val pkgName = bootstrapPackage.get().trim().ifEmpty { DEFAULT_BOOTSTRAP_PACKAGE }
        val autoInstall = autoInstallKNodeRuntime.getOrElse(true)
        val builtins = requiredNodeBuiltins.getOrElse(emptyList())
        val preloadCalls = bootstrapPreloadCalls.getOrElse(emptyList())

        val source = renderSelectiveBootstrapSource(
            packageName = pkgName,
            autoInstallKNodeRuntime = autoInstall,
            requiredNodeBuiltins = builtins,
            bootstrapPreloadCalls = preloadCalls
        )

        val pkgDir = File(rootDir, pkgName.replace('.', '/'))
        pkgDir.mkdirs()
        val outFile = File(pkgDir, GENERATED_FILE_NAME)

        // Remove stale generated bootstrap files if the package changed across builds.
        if (rootDir.isDirectory) {
            rootDir.walkTopDown()
                .filter { it.isFile && it.name == GENERATED_FILE_NAME && it.canonicalFile != outFile.canonicalFile }
                .forEach { it.delete() }
        }

        if (!outFile.isFile || outFile.readText(Charsets.UTF_8) != source) {
            outFile.writeText(source, Charsets.UTF_8)
        }
    }

    companion object {
        const val GENERATED_FILE_NAME = "KNodeNpmSelectiveBootstrap.kt"
        const val DEFAULT_BOOTSTRAP_PACKAGE = "com.nexustools.knode.npm.generated"

        data class BuiltinFactoryBinding(
            val canonicalName: String,
            val moduleIdEnum: String,
            val nodeJsModuleClass: String
        )

        private val BUILTIN_BINDINGS: Map<String, BuiltinFactoryBinding> = listOf(
            BuiltinFactoryBinding("fs", "FS", "NodeJsFsModule"),
            BuiltinFactoryBinding("path", "PATH", "NodeJsPathModule"),
            BuiltinFactoryBinding("os", "OS", "NodeJsOsModule"),
            BuiltinFactoryBinding("stream", "STREAM", "NodeJsStreamModule"),
            BuiltinFactoryBinding("net", "NET", "NodeJsNetModule"),
            BuiltinFactoryBinding("tls", "TLS", "NodeJsTlsModule"),
            BuiltinFactoryBinding("dgram", "DGRAM", "NodeJsDgramModule"),
            BuiltinFactoryBinding("dns", "DNS", "NodeJsDnsModule"),
            BuiltinFactoryBinding("http", "HTTP", "NodeJsHttpModule"),
            BuiltinFactoryBinding("https", "HTTPS", "NodeJsHttpsModule"),
            BuiltinFactoryBinding("http2", "HTTP2", "NodeJsHttp2Module"),
            BuiltinFactoryBinding("crypto", "CRYPTO", "NodeJsCryptoModule"),
            BuiltinFactoryBinding("zlib", "ZLIB", "NodeJsZlibModule"),
            BuiltinFactoryBinding("url", "URL", "NodeJsUrlModule"),
            BuiltinFactoryBinding("querystring", "QUERYSTRING", "NodeJsQueryStringModule"),
            BuiltinFactoryBinding("punycode", "PUNYCODE", "NodeJsPunycodeModule"),
            BuiltinFactoryBinding("util", "UTIL", "NodeJsUtilModule"),
            BuiltinFactoryBinding("string_decoder", "STRING_DECODER", "NodeJsStringDecoderModule"),
            BuiltinFactoryBinding("assert", "ASSERT", "NodeJsAssertModule"),
            BuiltinFactoryBinding("timers", "TIMERS", "NodeJsTimersModule"),
            BuiltinFactoryBinding("console", "CONSOLE", "NodeJsConsoleModule"),
            BuiltinFactoryBinding("tty", "TTY", "NodeJsTtyModule"),
            BuiltinFactoryBinding("child_process", "CHILD_PROCESS", "NodeJsChildProcessModule"),
            BuiltinFactoryBinding("worker_threads", "WORKER_THREADS", "NodeJsWorkerThreadsModule"),
            BuiltinFactoryBinding("cluster", "CLUSTER", "NodeJsClusterModule"),
            BuiltinFactoryBinding("readline", "READLINE", "NodeJsReadlineModule"),
            BuiltinFactoryBinding("perf_hooks", "PERF_HOOKS", "NodeJsPerfHooksModule"),
            BuiltinFactoryBinding("async_hooks", "ASYNC_HOOKS", "NodeJsAsyncHooksModule"),
            BuiltinFactoryBinding("diagnostics_channel", "DIAGNOSTICS_CHANNEL", "NodeJsDiagnosticsChannelModule"),
            BuiltinFactoryBinding("vm", "VM", "NodeJsVmModule"),
            BuiltinFactoryBinding("v8", "V8", "NodeJsV8Module"),
            BuiltinFactoryBinding("inspector", "INSPECTOR", "NodeJsInspectorModule"),
            BuiltinFactoryBinding("module", "MODULE", "NodeJsModuleLoaderModule"),
            BuiltinFactoryBinding("fetch", "FETCH", "NodeJsFetchModule"),
            BuiltinFactoryBinding("webstreams", "WEBSTREAMS", "NodeJsWebStreamsModule")
        ).associateBy { it.canonicalName }

        /**
         * Resolves a Node built-in name or specifier (e.g. `"node:zlib"`, `"zlib"`, `"stream/web"`)
         * to its [BuiltinFactoryBinding], failing fast on unknown names.
         */
        fun resolveBuiltinBinding(rawName: String): BuiltinFactoryBinding {
            val cleaned = rawName.trim().removePrefix("node:")
            val canonical = when (cleaned) {
                "stream/web" -> "webstreams"
                "stringDecoder" -> "string_decoder"
                "childProcess" -> "child_process"
                "workerThreads" -> "worker_threads"
                "perfHooks" -> "perf_hooks"
                "asyncHooks" -> "async_hooks"
                "diagnosticsChannel" -> "diagnostics_channel"
                else -> cleaned.replace('-', '_').lowercase()
            }
            return BUILTIN_BINDINGS[canonical]
                ?: throw IllegalArgumentException(
                    "Unknown Node.js built-in module in requiredNodeBuiltins: '$rawName'"
                )
        }

        /**
         * Renders the selective Kotlin/JS bootstrap source without referencing monolithic `KNodeNodeJsRuntime`.
         */
        fun renderSelectiveBootstrapSource(
            packageName: String,
            autoInstallKNodeRuntime: Boolean,
            requiredNodeBuiltins: List<String>,
            bootstrapPreloadCalls: List<String> = emptyList()
        ): String {
            val pkg = packageName.trim().ifEmpty { DEFAULT_BOOTSTRAP_PACKAGE }
            val cleanPreloads = bootstrapPreloadCalls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

            if (!autoInstallKNodeRuntime && cleanPreloads.isEmpty()) {
                return buildString {
                    appendLine("package $pkg")
                    appendLine()
                    appendLine("// autoInstallKNodeRuntime = false; no KNode Node.js runtime bootstrap generated.")
                }
            }

            val resolvedBindings = if (autoInstallKNodeRuntime) {
                requiredNodeBuiltins
                    .map { resolveBuiltinBinding(it) }
                    .distinctBy { it.moduleIdEnum }
            } else {
                emptyList()
            }

            val lines = mutableListOf<String>()
            lines.add("@file:OptIn(ExperimentalStdlibApi::class, ExperimentalJsExport::class)")
            lines.add("")
            lines.add("package $pkg")
            lines.add("")
            if (autoInstallKNodeRuntime) {
                lines.add("import com.nexustools.knode.loop.KNodeEventLoop")
                lines.add("import com.nexustools.knode.nodejs.NodeJsEventLoopHook")
                lines.add("import com.nexustools.knode.nodejs.NodeJsProcessBackend")
                for (binding in resolvedBindings) {
                    lines.add("import com.nexustools.knode.nodejs.${binding.nodeJsModuleClass}")
                }
                if (resolvedBindings.isNotEmpty()) {
                    lines.add("import com.nexustools.knode.runtime.KNodeModuleId")
                    lines.add("import com.nexustools.knode.runtime.KNodeModuleRegistry")
                }
                lines.add("import com.nexustools.knode.runtime.KNodeProcess")
            }
            lines.add("import kotlin.ExperimentalStdlibApi")
            lines.add("import kotlin.js.EagerInitialization")
            lines.add("import kotlin.js.ExperimentalJsExport")
            lines.add("")
            lines.add("@EagerInitialization")
            lines.add("private val knodeNpmBootstrapInstalled: Boolean = run {")
            if (autoInstallKNodeRuntime) {
                lines.add("    val isNodeJsRuntime: Boolean = js(\"typeof process !== 'undefined' && process !== null && typeof process.versions === 'object' && process.versions !== null && typeof process.versions.node === 'string'\") as Boolean")
                lines.add("    if (isNodeJsRuntime) {")
                lines.add("        if (KNodeProcess.platform == \"unknown\") {")
                lines.add("            KNodeProcess.installBackend(NodeJsProcessBackend())")
                lines.add("            KNodeEventLoop.default.callbackDispatcher = NodeJsEventLoopHook().defaultDispatcher")
                lines.add("        }")
                for (binding in resolvedBindings) {
                    lines.add("        if (!KNodeModuleRegistry.isRegistered(KNodeModuleId.${binding.moduleIdEnum})) {")
                    lines.add("            KNodeModuleRegistry.registerFactory(KNodeModuleId.${binding.moduleIdEnum}) { ${binding.nodeJsModuleClass}() }")
                    lines.add("        }")
                }
                lines.add("    }")
            }
            for (preloadCall in cleanPreloads) {
                lines.add("    $preloadCall")
            }
            lines.add("    true")
            lines.add("}")
            lines.add("")
            return lines.joinToString("\n")
        }
    }
}
