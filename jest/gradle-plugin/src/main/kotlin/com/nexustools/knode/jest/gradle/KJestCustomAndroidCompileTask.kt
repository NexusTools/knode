package com.nexustools.knode.jest.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileCollection
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion
import java.io.File
import javax.inject.Inject

/**
 * Compiles Android `jest` / `commonJest` Kotlin sources via `K2JVMCompiler` (`-Xmulti-platform`
 * fragment refinement) independently of AGP's test-component lifecycle.
 */
@CacheableTask
abstract class KJestCustomAndroidCompileTask : DefaultTask() {
    @get:Inject
    abstract val execOperations: ExecOperations

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val commonSourceFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val androidSourceFiles: ConfigurableFileCollection

    @get:Classpath
    abstract val compileClasspath: ConfigurableFileCollection

    @get:Classpath
    @get:Optional
    abstract val friendPaths: ConfigurableFileCollection

    @get:Classpath
    abstract val compilerClasspath: ConfigurableFileCollection

    @get:Input
    abstract val moduleName: Property<String>

    @get:Input
    abstract val jvmTargetVersion: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    init {
        jvmTargetVersion.convention("11")
    }

    @TaskAction
    fun compile() {
        val outDir = outputDir.get().asFile
        if (outDir.exists()) {
            outDir.deleteRecursively()
        }
        outDir.mkdirs()

        val commonFiles = commonSourceFiles.files
            .asSequence()
            .filter { it.isFile && it.extension == "kt" }
            .distinctBy { it.canonicalFile }
            .sortedBy { it.absolutePath }
            .toList()
        val commonCanonical = commonFiles.map { it.canonicalFile }.toSet()

        val androidFiles = androidSourceFiles.files
            .asSequence()
            .filter { it.isFile && it.extension == "kt" }
            .distinctBy { it.canonicalFile }
            .sortedBy { it.absolutePath }
            .toList()
        val androidOnly = androidFiles.filter { it.canonicalFile !in commonCanonical }

        if (commonFiles.isEmpty() && androidFiles.isEmpty()) {
            return
        }

        val cpEntries = compileClasspath.files
            .asSequence()
            .filter { it.exists() }
            .distinctBy { it.canonicalFile }
            .map { it.absolutePath }
            .toList()

        val friendEntries = friendPaths.files
            .asSequence()
            .filter { it.exists() }
            .distinctBy { it.canonicalFile }
            .map { it.absolutePath }
            .toList()

        val argsList = mutableListOf<String>()
        argsList.add("-d")
        argsList.add(outDir.absolutePath)
        argsList.add("-module-name")
        argsList.add(moduleName.get())
        argsList.add("-jvm-target")
        argsList.add(jvmTargetVersion.getOrElse("11"))
        argsList.add("-no-stdlib")
        if (cpEntries.isNotEmpty()) {
            argsList.add("-classpath")
            argsList.add(cpEntries.joinToString(File.pathSeparator))
        }
        if (friendEntries.isNotEmpty()) {
            argsList.add("-Xfriend-paths=${friendEntries.joinToString(",")}")
        }

        val sourceFilesToCompile: List<File>
        if (commonFiles.isNotEmpty()) {
            argsList.add("-Xmulti-platform")
            argsList.add("-Xfragments=common,android")
            argsList.add("-Xfragment-refines=android:common")
            for (f in commonFiles) {
                argsList.add("-Xfragment-sources=common:${f.absolutePath}")
            }
            for (f in androidOnly) {
                argsList.add("-Xfragment-sources=android:${f.absolutePath}")
            }
            sourceFilesToCompile = commonFiles + androidOnly
        } else {
            sourceFilesToCompile = androidFiles
        }

        for (f in sourceFilesToCompile) {
            argsList.add(f.absolutePath)
        }

        temporaryDir.mkdirs()
        val argFile = File(temporaryDir, "kjest-android-compile.args")
        argFile.writeText(
            argsList.joinToString("\n") { formatArgFileToken(it) } + "\n",
            Charsets.UTF_8
        )

        execOperations.javaexec {
            classpath = compilerClasspath
            mainClass.set("org.jetbrains.kotlin.cli.jvm.K2JVMCompiler")
            args = listOf("@${argFile.absolutePath}")
        }
    }

    private fun formatArgFileToken(token: String): String {
        val needsQuote = token.any { it.isWhitespace() || it == '"' || it == '\'' || it == '\\' }
        if (!needsQuote) return token
        val escaped = token
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        return "\"$escaped\""
    }

    companion object {
        fun resolveKotlinCompilerClasspath(project: Project): FileCollection {
            val kgpCompilerCfg = project.configurations.findByName("kotlinCompilerClasspath")
                ?.takeIf { it.isCanBeResolved && !it.allDependencies.isEmpty() }
            if (kgpCompilerCfg != null) {
                return kgpCompilerCfg
            }
            val pluginCfg = project.configurations.findByName("kotlinCompilerPluginClasspath")
                ?.takeIf { it.isCanBeResolved && !it.allDependencies.isEmpty() }
            if (pluginCfg != null) {
                return pluginCfg
            }
            val kotlinVersion = try {
                project.getKotlinPluginVersion().takeIf { it.isNotBlank() }
            } catch (err: IllegalStateException) {
                throw GradleException("Unable to determine Kotlin plugin version for Android kjest compilation: ${err.message}", err)
            } ?: throw GradleException("Unable to determine Kotlin plugin version for Android kjest compilation (blank version).")
            val dep = project.dependencies.create("org.jetbrains.kotlin:kotlin-compiler-embeddable:$kotlinVersion")
            return project.configurations.detachedConfiguration(dep).apply {
                isTransitive = true
            }
        }
    }
}
