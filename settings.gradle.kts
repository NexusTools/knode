rootProject.name = "knode"

pluginManagement {
    if (file("jest/gradle-plugin/build.gradle.kts").isFile) {
        includeBuild("jest/gradle-plugin") {
            name = "knode-jest-gradle-plugin"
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
    ":extensions:aitooling" to "extensions/aitooling",
    ":extensions:daemon" to "extensions/daemon",
    ":extensions:location" to "extensions/location",
    ":extensions:usb" to "extensions/usb",
    ":extensions:bluetooth" to "extensions/bluetooth",
    ":extensions:webauthn" to "extensions/webauthn",
    ":extensions:schema" to "extensions/schema"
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
