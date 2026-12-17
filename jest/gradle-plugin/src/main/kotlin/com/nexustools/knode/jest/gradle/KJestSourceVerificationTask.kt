package com.nexustools.knode.jest.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Verifies that project test sources exclusively use `com.nexustools.knode.jest` (no `org.junit`
 * or `kotlin.test`), enforces legacy test-directory bans when configured, detects skipped or
 * tautological test anti-patterns, and checks `*Main`/`main` production sources for forbidden
 * hygiene patterns (`runCatching`, empty `catch (_: ...)`, CAS spinlocks, `system()`/`popen()`)
 * outside comments and string literals.
 */
abstract class KJestSourceVerificationTask : DefaultTask() {
    @get:InputDirectory
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val srcRootDir: DirectoryProperty

    @get:Input
    abstract val allowLegacyTestSourceSets: Property<Boolean>

    @get:Input
    abstract val enforceAntiCheat: Property<Boolean>

    @get:Input
    abstract val skipAntiCheatForProject: Property<Boolean>

    @get:Input
    abstract val enforceMainSourceHygiene: Property<Boolean>

    @get:Input
    abstract val skipMainSourceHygieneForProject: Property<Boolean>

    @get:Input
    abstract val allowSkipModifierSelfTests: Property<Boolean>

    @get:Input
    abstract val allowedSourceSetTreeSuffixes: ListProperty<String>

    @get:Input
    abstract val extraForbiddenPatterns: ListProperty<String>

    @get:Input
    @get:Optional
    abstract val errorHeadline: Property<String>

    init {
        allowLegacyTestSourceSets.convention(false)
        enforceAntiCheat.convention(true)
        skipAntiCheatForProject.convention(false)
        enforceMainSourceHygiene.convention(true)
        skipMainSourceHygieneForProject.convention(false)
        allowSkipModifierSelfTests.convention(false)
        allowedSourceSetTreeSuffixes.convention(emptyList())
        extraForbiddenPatterns.convention(emptyList())
    }

    @TaskAction
    fun verify() {
        val srcRoot = srcRootDir.orNull?.asFile ?: return
        if (!srcRoot.isDirectory) return

        val allowLegacy = allowLegacyTestSourceSets.getOrElse(false)
        val checkAntiCheat = enforceAntiCheat.getOrElse(true) && !skipAntiCheatForProject.getOrElse(false)
        val checkMainHygiene = enforceMainSourceHygiene.getOrElse(true) && !skipMainSourceHygieneForProject.getOrElse(false)
        val allowSkipSelfTests = allowSkipModifierSelfTests.getOrElse(false)
        val extraSuffixes = allowedSourceSetTreeSuffixes.getOrElse(emptyList())
        val extraPatterns = extraForbiddenPatterns.getOrElse(emptyList()).filter { it.isNotBlank() }

        val violations = mutableListOf<String>()
        val childDirs = srcRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        for (childDir in childDirs) {
            val dirName = childDir.name
            val isMainSource = isMainSourceDirName(dirName)
            val isCanonicalJest = isCanonicalJestSourceDirName(dirName, extraSuffixes)
            val isLegacyTest = !isCanonicalJest && isLegacyTestSourceDirName(dirName, extraSuffixes)
            if (!isCanonicalJest && !isLegacyTest && !(checkMainHygiene && isMainSource)) {
                continue
            }

            val ktFiles = childDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.absolutePath }
                .toList()

            if (isMainSource && !isCanonicalJest && !isLegacyTest) {
                for (file in ktFiles) {
                    val cleaned = stripCommentsAndStrings(file.readText(Charsets.UTF_8))
                    if (ANTI_CHEAT_RUN_CATCHING_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden runCatching usage in main source: ${file.absolutePath}")
                    }
                    if (MAIN_EMPTY_CATCH_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden empty catch (_: ...) block in main source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_BUSY_WAIT_CAS_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden busy-wait compareAndSet spinloop in main source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_POSIX_SYSTEM_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden platform.posix.system() call in main source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_POPEN_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden popen() call in main source: ${file.absolutePath}")
                    }
                }
                continue
            }

            if (isLegacyTest && !allowLegacy) {
                for (file in ktFiles) {
                    violations.add(
                        "Legacy test directory 'src/$dirName' forbidden; move to '*Jest': ${file.absolutePath}"
                    )
                }
                continue
            }

            for (file in ktFiles) {
                val raw = file.readText(Charsets.UTF_8)
                val cleaned = stripCommentsAndStrings(raw)

                if (cleaned.contains("org.junit") ||
                    cleaned.contains("import kotlin.test") ||
                    cleaned.contains("kotlin.test.") ||
                    cleaned.contains("@RunWith")
                ) {
                    violations.add("Forbidden JUnit / kotlin.test usage: ${file.absolutePath}")
                }

                for (pattern in extraPatterns) {
                    if (cleaned.contains(pattern)) {
                        violations.add("Forbidden pattern '$pattern': ${file.absolutePath}")
                    }
                }

                if (checkAntiCheat) {
                    if (!allowSkipSelfTests &&
                        (ANTI_CHEAT_SKIP_CALL_REGEX.containsMatchIn(cleaned) ||
                            ANTI_CHEAT_DOT_SKIP_REGEX.containsMatchIn(cleaned))
                    ) {
                        violations.add("Forbidden skipped test call (xit/xdescribe/it.skip/describe.skip): ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_TODO_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden TODO() stub in test source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_TAUTOLOGY_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden tautological expect() assertion in test source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_RUN_CATCHING_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden runCatching usage in test source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_BUSY_WAIT_CAS_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden busy-wait compareAndSet spinloop in test source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_POSIX_SYSTEM_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden platform.posix.system() call in test source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_POPEN_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden popen() call in test source: ${file.absolutePath}")
                    }
                    if (ANTI_CHEAT_TYPEALIAS_REGEX.containsMatchIn(cleaned)) {
                        violations.add("Forbidden typealias shim in test source: ${file.absolutePath}")
                    }
                }
            }
        }

        if (violations.isNotEmpty()) {
            val headline = errorHeadline.orNull?.takeIf { it.isNotBlank() }
                ?: "Legacy JUnit / kotlin.test or test policy violation detected in Jest-configured project:"
            throw GradleException(
                "$headline\n" + violations.joinToString("\n") { " - $it" }
            )
        }
    }

    companion object {
        private val ANTI_CHEAT_SKIP_CALL_REGEX = Regex("""\b(?:xit|xdescribe|itSkip|describeSkip)\s*\(""")
        private val ANTI_CHEAT_DOT_SKIP_REGEX = Regex("""\b(?:it|describe)\s*\.\s*skip\s*\(""")
        private val ANTI_CHEAT_TODO_REGEX = Regex("""\bTODO\s*\(""")
        private val ANTI_CHEAT_TAUTOLOGY_REGEX =
            Regex("""expect\s*\(\s*(?:true|false|0|1)\s*\)\s*\.\s*(?:toBe|toEqual)\s*\(\s*(?:true|false|0|1)\s*\)""")
        private val ANTI_CHEAT_RUN_CATCHING_REGEX = Regex("""\brunCatching\s*[({]""")
        private val ANTI_CHEAT_BUSY_WAIT_CAS_REGEX = Regex("""while\s*\(\s*!.*compareAndSet\b""")
        private val ANTI_CHEAT_POSIX_SYSTEM_REGEX = Regex("""\bplatform\.posix\.system\s*\(""")
        private val ANTI_CHEAT_POPEN_REGEX = Regex("""\bpopen\s*\(""")
        private val ANTI_CHEAT_TYPEALIAS_REGEX = Regex("""(?m)^\s*(?:public|internal|private)?\s*typealias\s+""")
        private val MAIN_EMPTY_CATCH_REGEX = Regex("""\bcatch\s*\(\s*_\s*:\s*[^)]+\)\s*\{\s*\}""")

        internal fun isMainSourceDirName(dirName: String): Boolean =
            dirName == "main" || dirName.endsWith("Main")

        internal fun isCanonicalJestSourceDirName(
            dirName: String,
            extraSuffixes: List<String> = emptyList()
        ): Boolean {
            if (dirName == "jest" || dirName.endsWith("Jest")) return true
            for (rawSuffix in extraSuffixes) {
                val suffix = rawSuffix.trim()
                if (suffix.isEmpty()) continue
                val decapitalized = suffix.replaceFirstChar { it.lowercaseChar() }
                if (dirName == decapitalized || dirName.endsWith(suffix)) {
                    return true
                }
            }
            return false
        }

        internal fun isLegacyTestSourceDirName(
            dirName: String,
            extraSuffixes: List<String> = emptyList()
        ): Boolean =
            !isCanonicalJestSourceDirName(dirName, extraSuffixes) &&
                (dirName == "test" || dirName.endsWith("Test"))

        fun stripCommentsAndStrings(source: String): String =
            KJestSourceLexer.stripCommentsAndStrings(source)
    }
}
