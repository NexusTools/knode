rootProject.name = "knode"

pluginManagement {
    if (file("jest/gradle-plugin/build.gradle.kts").isFile) {
        includeBuild("jest/gradle-plugin") {
            name = "knode-jest-gradle-plugin"
        }
    }
    if (file("npm-gradle-plugin/build.gradle.kts").isFile) {
        includeBuild("npm-gradle-plugin") {
            name = "knode-npm-gradle-plugin"
        }
    }
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

if (file("jest/gradle-plugin/build.gradle.kts").isFile) {
    val canonicalJestDir = file("jest/gradle-plugin").canonicalFile
    val ancestorHasDirectJestPlugin = run {
        var p = gradle.parent
        var found = false
        while (p != null && !found) {
            found = runCatching {
                p.includedBuilds.any { it.projectDir.canonicalFile == canonicalJestDir }
            }.getOrElse { false }
            p = p.parent
        }
        found
    }
    if (!ancestorHasDirectJestPlugin) {
        val selfIdentity = runCatching {
            gradle.javaClass.getMethod("getIdentityPath").invoke(gradle)?.toString()
        }.getOrNull().orEmpty().trimStart(':')
        val childIdentity = if (selfIdentity.isEmpty()) "knode-jest-gradle-plugin" else "$selfIdentity:knode-jest-gradle-plugin"
        val targetProjectPath = if (!childIdentity.contains(':')) ":" else ":${childIdentity.replace(Regex("[^A-Za-z0-9_-]"), "_")}"
        includeBuild("jest/gradle-plugin") {
            name = "knode-jest-gradle-plugin"
            dependencySubstitution {
                substitute(module("com.nexustools.knode.jest:knode-jest-gradle-plugin")).using(project(targetProjectPath))
            }
        }
    }
}

if (file("npm-gradle-plugin/build.gradle.kts").isFile) {
    val canonicalNpmDir = file("npm-gradle-plugin").canonicalFile
    val ancestorHasDirectNpmPlugin = run {
        var p = gradle.parent
        var found = false
        while (p != null && !found) {
            found = runCatching {
                p.includedBuilds.any { it.projectDir.canonicalFile == canonicalNpmDir }
            }.getOrElse { false }
            p = p.parent
        }
        found
    }
    if (!ancestorHasDirectNpmPlugin) {
        val selfIdentity = runCatching {
            gradle.javaClass.getMethod("getIdentityPath").invoke(gradle)?.toString()
        }.getOrNull().orEmpty().trimStart(':')
        val childIdentity = if (selfIdentity.isEmpty()) "knode-npm-gradle-plugin" else "$selfIdentity:knode-npm-gradle-plugin"
        val targetProjectPath = if (!childIdentity.contains(':')) ":" else ":${childIdentity.replace(Regex("[^A-Za-z0-9_-]"), "_")}"
        includeBuild("npm-gradle-plugin") {
            name = "knode-npm-gradle-plugin"
            dependencySubstitution {
                substitute(module("com.nexustools.knode.npm:knode-npm-gradle-plugin")).using(project(targetProjectPath))
            }
        }
    }
}

dependencyResolutionManagement {
    repositories {
        google {
            mavenContent {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroupAndSubgroups("com.google")
            }
        }
        mavenCentral()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

include(":common")
include(":system")
include(":jvm")
include(":apple")
include(":desktop")
include(":mobile")
include(":web")
include(":nodejs")

// Per-Module Built-In Node.js Libraries (native shared libs knode-mod-<name>.dll/.so/.dylib; embedded classes on JVM/Mobile/Web)
val builtinModules = listOf(
    "fs",
    "path",
    "os",
    "stream",
    "net",
    "tls",
    "dgram",
    "dns",
    "http",
    "https",
    "http2",
    "crypto",
    "zlib",
    "url",
    "querystring",
    "punycode",
    "util",
    "string-decoder",
    "assert",
    "timers",
    "console",
    "tty",
    "child-process",
    "worker-threads",
    "cluster",
    "readline",
    "perf-hooks",
    "async-hooks",
    "diagnostics-channel",
    "vm",
    "v8",
    "inspector",
    "module",
    "fetch",
    "webstreams"
)
builtinModules.forEach { modName ->
    val modDir = file("modules/$modName")
    if (modDir.isDirectory && file("modules/$modName/build.gradle.kts").isFile) {
        include(":modules:$modName")
    }
}

// First-Party Extensions (knode-ext-<name>)
listOf(
    ":extensions:binarycodecs" to "extensions/binarycodecs",
    ":extensions:ipc" to "extensions/ipc",
    ":extensions:htmlparser" to "extensions/htmlparser",
    ":extensions:websockets:common" to "extensions/websockets/common",
    ":extensions:websockets:client" to "extensions/websockets/client",
    ":extensions:websockets:server" to "extensions/websockets/server",
    ":extensions:socket.io:common" to "extensions/socket.io/common",
    ":extensions:socket.io:client" to "extensions/socket.io/client",
    ":extensions:socket.io:server" to "extensions/socket.io/server",
    ":extensions:ftp:common" to "extensions/ftp/common",
    ":extensions:ftp:client" to "extensions/ftp/client",
    ":extensions:ftp:server" to "extensions/ftp/server",
    ":extensions:mail:common" to "extensions/mail/common",
    ":extensions:mail:smtp" to "extensions/mail/smtp",
    ":extensions:mail:imap" to "extensions/mail/imap",
    ":extensions:mail:pop3" to "extensions/mail/pop3",
    ":extensions:mysql" to "extensions/mysql",
    ":extensions:webrtc" to "extensions/webrtc",
    ":extensions:gamepad" to "extensions/gamepad",
    ":extensions:nulllogger" to "extensions/nulllogger",
    ":extensions:fetchcache" to "extensions/fetchcache",
    ":extensions:aitooling:common" to "extensions/aitooling/common",
    ":extensions:aitooling:openai" to "extensions/aitooling/openai",
    ":extensions:aitooling:claude" to "extensions/aitooling/claude",
    ":extensions:aitooling:gemini" to "extensions/aitooling/gemini",
    ":extensions:aitooling:grok" to "extensions/aitooling/grok",
    ":extensions:aitooling:lmstudio" to "extensions/aitooling/lmstudio",
    ":extensions:aitooling:antigravity" to "extensions/aitooling/antigravity",
    ":extensions:aitooling:copilot" to "extensions/aitooling/copilot",
    ":extensions:daemon" to "extensions/daemon",
    ":extensions:location" to "extensions/location",
    ":extensions:usb" to "extensions/usb",
    ":extensions:bluetooth" to "extensions/bluetooth",
    ":extensions:wifi" to "extensions/wifi",
    ":extensions:serial" to "extensions/serial",
    ":extensions:webauthn" to "extensions/webauthn",
    ":extensions:schema" to "extensions/schema",
    ":extensions:opc" to "extensions/opc",
    ":extensions:ast:common" to "extensions/ast/common",
    ":extensions:ast:kotlin" to "extensions/ast/kotlin",
    ":extensions:ast:java" to "extensions/ast/java",
    ":extensions:ast:javascript" to "extensions/ast/javascript",
    ":extensions:ast:typescript" to "extensions/ast/typescript",
    ":extensions:ast:php" to "extensions/ast/php",
    ":extensions:ast:swift" to "extensions/ast/swift",
    ":extensions:ast:python" to "extensions/ast/python",
    ":extensions:ast:c" to "extensions/ast/c",
    ":extensions:ast:cpp" to "extensions/ast/cpp",
    ":extensions:ast:objc" to "extensions/ast/objc",
    ":extensions:ast:csharp" to "extensions/ast/csharp",
    ":extensions:ast:rust" to "extensions/ast/rust",
    ":extensions:ast:go" to "extensions/ast/go",
    ":extensions:ast:dart" to "extensions/ast/dart",
    ":extensions:ast:ruby" to "extensions/ast/ruby",
    ":extensions:ast:sql" to "extensions/ast/sql",
    ":extensions:ast:html" to "extensions/ast/html",
    ":extensions:ast:css" to "extensions/ast/css",
    ":extensions:ast:json" to "extensions/ast/json",
    ":extensions:ast:yaml" to "extensions/ast/yaml",
    ":extensions:ast:toml" to "extensions/ast/toml",
    ":extensions:ast:markdown" to "extensions/ast/markdown",
    ":extensions:ast:shell" to "extensions/ast/shell",
    ":extensions:ast:glsl" to "extensions/ast/glsl",
    ":extensions:codeanalysis" to "extensions/codeanalysis",
    ":extensions:express" to "extensions/express"
).forEach { (projPath, relDir) ->
    if (file("$relDir/build.gradle.kts").isFile) {
        include(projPath)
    }
}

// Root Jest Project (zero JUnit!)
listOf(
    ":jest:core" to "jest/core",
    ":jest:cli" to "jest/cli"
).forEach { (projPath, relDir) ->
    if (file("$relDir/build.gradle.kts").isFile) {
        include(projPath)
    }
}
// Removed conditional duplicate include(":jest:gradle-plugin") — always included via pluginManagement includeBuild above.

// Open Base Gradle & IDEA Plugins
if (file("gradle-plugin/build.gradle.kts").isFile) {
    include(":gradle-plugin")
}
if (file("idea-plugin/build.gradle.kts").isFile) {
    include(":idea-plugin")
}

// Conformance & Test Suites
if (file("tests/build.gradle.kts").isFile) {
    include(":tests")
}
if (file("conformance/nodejs-suite/build.gradle.kts").isFile) {
    include(":conformance:nodejs-suite")
}
