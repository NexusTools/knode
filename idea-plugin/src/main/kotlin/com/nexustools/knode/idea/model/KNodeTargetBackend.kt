package com.nexustools.knode.idea.model

/**
 * Target platform backends selectable for a KNode project in IDE wizards and build inspectors.
 */
enum class KNodeTargetBackend(
    val id: String,
    val displayName: String,
    val gradleDslCall: String,
    val category: Category,
    val requiresAndroidPlugin: Boolean = false,
    val isServerCapable: Boolean = false
) {
    JVM(
        id = "jvm",
        displayName = "JVM",
        gradleDslCall = "jvm()",
        category = Category.SERVER_AND_DESKTOP,
        isServerCapable = true
    ),
    WINDOWS(
        id = "windows",
        displayName = "Windows Native (mingwX64)",
        gradleDslCall = "windows()",
        category = Category.SERVER_AND_DESKTOP,
        isServerCapable = true
    ),
    MACOS(
        id = "macos",
        displayName = "macOS Native (macosArm64 / macosX64)",
        gradleDslCall = "macos()",
        category = Category.SERVER_AND_DESKTOP,
        isServerCapable = true
    ),
    LINUX(
        id = "linux",
        displayName = "Linux Native (linuxX64 / linuxArm64)",
        gradleDslCall = "linux()",
        category = Category.SERVER_AND_DESKTOP,
        isServerCapable = true
    ),
    ANDROID(
        id = "android",
        displayName = "Android",
        gradleDslCall = "android()",
        category = Category.MOBILE,
        requiresAndroidPlugin = true
    ),
    IOS(
        id = "ios",
        displayName = "iOS",
        gradleDslCall = "ios()",
        category = Category.MOBILE
    ),
    IPADOS(
        id = "ipados",
        displayName = "iPadOS",
        gradleDslCall = "ipados()",
        category = Category.MOBILE
    ),
    WEB(
        id = "web",
        displayName = "Web Browser (JS / WasmJs)",
        gradleDslCall = "web()",
        category = Category.JS_AND_WASM
    ),
    NODEJS(
        id = "nodejs",
        displayName = "Node.js (JS / WasmJs)",
        gradleDslCall = "nodejs()",
        category = Category.JS_AND_WASM,
        isServerCapable = true
    );

    enum class Category(val title: String) {
        SERVER_AND_DESKTOP("Server & Native Desktop"),
        MOBILE("Mobile"),
        JS_AND_WASM("JS & WebAssembly")
    }

    companion object {
        fun serverDefaults(): Set<KNodeTargetBackend> =
            linkedSetOf(JVM, WINDOWS, MACOS, LINUX, NODEJS)

        fun desktopDefaults(): Set<KNodeTargetBackend> =
            linkedSetOf(WINDOWS, MACOS, LINUX, JVM)

        fun mobileDefaults(): Set<KNodeTargetBackend> =
            linkedSetOf(ANDROID, IOS, IPADOS)

        fun jsAndWasmDefaults(): Set<KNodeTargetBackend> =
            linkedSetOf(WEB, NODEJS)

        fun allTargets(): Set<KNodeTargetBackend> =
            values().toCollection(linkedSetOf())

        fun findByDslCall(line: String): KNodeTargetBackend? {
            val trimmed = line.trim()
            return values().firstOrNull { backend ->
                trimmed.startsWith(backend.gradleDslCall) ||
                    trimmed.startsWith("${backend.id}(")
            }
        }
    }
}
