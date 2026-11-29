package com.nexustools.knode.conformance.nodejs

import java.util.Locale

/**
 * Host platform variables used to evaluate upstream Node.js `.status` section predicates
 * (`$system`, `$arch`, `$mode`, `$type`).
 */
data class NodeHostEnvironment(
    val system: String,
    val arch: String,
    val mode: String = "release",
    val type: String = "normal"
) {
    fun matchesSystem(candidate: String): Boolean {
        val norm = candidate.lowercase(Locale.ROOT)
        if (norm == system.lowercase(Locale.ROOT)) return true
        return (system == "macos" || system == "darwin") && (norm == "macos" || norm == "darwin")
    }

    fun matchesArch(candidate: String): Boolean {
        val norm = candidate.lowercase(Locale.ROOT)
        val cur = arch.lowercase(Locale.ROOT)
        if (norm == cur) return true
        return (cur == "arm64" && norm == "aarch64") || (cur == "ia32" && norm == "x86")
    }

    companion object {
        fun detectCurrent(
            mode: String = "release",
            type: String = "normal"
        ): NodeHostEnvironment {
            val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
            val system = when {
                osName.contains("win") -> "win32"
                osName.contains("mac") || osName.contains("darwin") -> "macos"
                osName.contains("linux") -> "linux"
                osName.contains("freebsd") -> "freebsd"
                osName.contains("sunos") || osName.contains("solaris") -> "solaris"
                osName.contains("aix") -> "aix"
                else -> osName
            }
            val osArch = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
            val arch = when {
                osArch == "amd64" || osArch == "x86_64" || osArch == "x64" -> "x64"
                osArch == "aarch64" || osArch == "arm64" -> "arm64"
                osArch == "x86" || osArch == "i386" || osArch == "i686" -> "ia32"
                osArch.startsWith("arm") -> "arm"
                osArch == "s390x" -> "s390x"
                else -> osArch
            }
            return NodeHostEnvironment(
                system = system,
                arch = arch,
                mode = mode.lowercase(Locale.ROOT),
                type = type.lowercase(Locale.ROOT)
            )
        }
    }
}
