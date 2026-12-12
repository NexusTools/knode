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
 * or `kotlin.test`), enforces legacy test-directory bans when configured, and detects skipped or
 * tautological test anti-patterns outside comments and string literals.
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
    abstract val allowSkipModifierSelfTests: Property<Boolean>

    @get:Input
    abstract val extraForbiddenPatterns: ListProperty<String>

    @get:Input
    @get:Optional
    abstract val errorHeadline: Property<String>

    init {
        allowLegacyTestSourceSets.convention(true)
        enforceAntiCheat.convention(true)
        skipAntiCheatForProject.convention(false)
        allowSkipModifierSelfTests.convention(false)
        extraForbiddenPatterns.convention(emptyList())
    }

    @TaskAction
    fun verify() {
        val srcRoot = srcRootDir.orNull?.asFile ?: return
        if (!srcRoot.isDirectory) return

        val allowLegacy = allowLegacyTestSourceSets.getOrElse(true)
        val checkAntiCheat = enforceAntiCheat.getOrElse(true) && !skipAntiCheatForProject.getOrElse(false)
        val allowSkipSelfTests = allowSkipModifierSelfTests.getOrElse(false)
        val extraPatterns = extraForbiddenPatterns.getOrElse(emptyList()).filter { it.isNotBlank() }

        val violations = mutableListOf<String>()
        val childDirs = srcRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        for (childDir in childDirs) {
            val dirName = childDir.name
            val isCanonicalJest = isCanonicalJestSourceDirName(dirName)
            val isLegacyTest = !isCanonicalJest && isLegacyTestSourceDirName(dirName)
            if (!isCanonicalJest && !isLegacyTest) {
                continue
            }

            val ktFiles = childDir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .sortedBy { it.absolutePath }
                .toList()

            if (isLegacyTest && !allowLegacy) {
                for (file in ktFiles) {
                    violations.add(
                        "Legacy test directory 'src/$dirName' forbidden; move to '*Jest' or '*JestElectricRunner': ${file.absolutePath}"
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

        internal fun isCanonicalJestSourceDirName(dirName: String): Boolean =
            dirName == "jest" ||
                dirName == "jestElectricRunner" ||
                dirName.endsWith("Jest") ||
                dirName.endsWith("JestElectricRunner")

        internal fun isLegacyTestSourceDirName(dirName: String): Boolean =
            !isCanonicalJestSourceDirName(dirName) &&
                (dirName == "test" || dirName.endsWith("Test"))

        fun stripCommentsAndStrings(source: String): String {
            val out = StringBuilder(source.length)
            var i = 0
            var blockDepth = 0
            var inLineComment = false
            var inString = false
            var inTripleString = false
            var inChar = false

            while (i < source.length) {
                val c = source[i]
                val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
                val next2 = if (i + 2 < source.length) source[i + 2] else '\u0000'

                when {
                    inLineComment -> {
                        if (c == '\n') {
                            inLineComment = false
                            out.append('\n')
                        }
                        i++
                    }
                    blockDepth > 0 -> {
                        if (c == '/' && next == '*') {
                            blockDepth++
                            i += 2
                        } else if (c == '*' && next == '/') {
                            blockDepth--
                            i += 2
                        } else {
                            if (c == '\n') out.append('\n')
                            i++
                        }
                    }
                    inTripleString -> {
                        if (c == '"' && next == '"' && next2 == '"') {
                            inTripleString = false
                            out.append("\"\"")
                            i += 3
                        } else {
                            if (c == '\n') out.append('\n')
                            i++
                        }
                    }
                    inString -> {
                        if (c == '\\') {
                            i += if (i + 1 < source.length) 2 else 1
                        } else if (c == '"') {
                            inString = false
                            out.append('"')
                            i++
                        } else {
                            if (c == '\n') out.append('\n')
                            i++
                        }
                    }
                    inChar -> {
                        if (c == '\\') {
                            i += if (i + 1 < source.length) 2 else 1
                        } else if (c == '\'') {
                            inChar = false
                            out.append('\'')
                            i++
                        } else {
                            i++
                        }
                    }
                    c == '/' && next == '/' -> {
                        inLineComment = true
                        i += 2
                    }
                    c == '/' && next == '*' -> {
                        blockDepth = 1
                        i += 2
                    }
                    c == '"' && next == '"' && next2 == '"' -> {
                        inTripleString = true
                        out.append("\"\"")
                        i += 3
                    }
                    c == '"' -> {
                        inString = true
                        out.append('"')
                        i++
                    }
                    c == '\'' -> {
                        inChar = true
                        out.append('\'')
                        i++
                    }
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            return out.toString()
        }
    }
}
