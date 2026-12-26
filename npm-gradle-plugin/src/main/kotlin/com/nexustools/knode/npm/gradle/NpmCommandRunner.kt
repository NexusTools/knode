package com.nexustools.knode.npm.gradle

import org.gradle.api.GradleException
import java.io.File
import java.util.Locale

internal object NpmCommandRunner {
    data class CommandResult(
        val exitCode: Int,
        val output: String
    )

    fun isWindows(): Boolean =
        System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT).contains("win")

    fun buildToolCommand(tool: String, args: List<String>): List<String> =
        if (isWindows() && tool != "node") {
            listOf("cmd", "/c", tool) + args
        } else {
            listOf(tool) + args
        }

    fun runTool(
        tool: String,
        args: List<String>,
        workingDir: File,
        description: String
    ): CommandResult {
        val cmd = buildToolCommand(tool, args)
        val process = ProcessBuilder(cmd)
            .directory(workingDir)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw GradleException(
                "$description failed (exitCode=$exitCode, command=${cmd.joinToString(" ")}):\n$output"
            )
        }
        return CommandResult(exitCode = exitCode, output = output)
    }
}
