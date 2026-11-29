package com.nexustools.knode.gradle

/**
 * DSL configuration controlling which KMP backend targets are enabled for a KNode project.
 */
open class KNodeBackendsConfig {
    open var jvmEnabled: Boolean = false
    open var desktopJvmEnabled: Boolean = false
    open var windowsEnabled: Boolean = false
    open var macosEnabled: Boolean = false
    open var linuxEnabled: Boolean = false
    open var androidEnabled: Boolean = false
    open var iosEnabled: Boolean = false
    open var ipadosEnabled: Boolean = false
    open var webEnabled: Boolean = false
    open var nodejsEnabled: Boolean = false

    open var windowsX64: Boolean = true
    open var windowsArm64: Boolean = false
    open var windowsX32: Boolean = false

    open var linuxX64: Boolean = true
    open var linuxArm64: Boolean = false

    open var macosArm64: Boolean = true
    open var macosX64: Boolean = false

    open var iosArm64: Boolean = true
    open var iosSimulatorArm64: Boolean = true
    open var iosX64: Boolean = false

    open var jsWebEnabled: Boolean = true
    open var wasmJsWebEnabled: Boolean = true
    open var jsNodeEnabled: Boolean = true
    open var wasmJsNodeEnabled: Boolean = true

    open var androidMinSdk: Int = 24
    open var androidCompileSdk: Int = 37
    open var androidTargetSdk: Int = 37

    open fun jvm(enabled: Boolean = true) {
        jvmEnabled = enabled
    }

    open fun desktopJvm(enabled: Boolean = true) {
        desktopJvmEnabled = enabled
        if (enabled) {
            jvmEnabled = true
        }
    }

    open fun windows(enabled: Boolean = true) {
        windowsEnabled = enabled
    }

    open fun macos(enabled: Boolean = true) {
        macosEnabled = enabled
    }

    open fun linux(enabled: Boolean = true) {
        linuxEnabled = enabled
    }

    open fun android(enabled: Boolean = true) {
        androidEnabled = enabled
    }

    open fun ios(enabled: Boolean = true) {
        iosEnabled = enabled
    }

    open fun ipados(enabled: Boolean = true) {
        ipadosEnabled = enabled
        if (enabled) {
            iosEnabled = true
        }
    }

    open fun web(enabled: Boolean = true) {
        webEnabled = enabled
    }

    open fun nodejs(enabled: Boolean = true) {
        nodejsEnabled = enabled
    }

    /**
     * Enables all native desktop targets (Windows, macOS, Linux).
     */
    open fun desktop() {
        windowsEnabled = true
        macosEnabled = true
        linuxEnabled = true
    }

    /**
     * Enables all mobile targets (Android, iOS, iPadOS).
     */
    open fun mobile() {
        androidEnabled = true
        iosEnabled = true
        ipadosEnabled = true
    }

    /**
     * Enables all Apple native targets (macOS, iOS, iPadOS).
     */
    open fun apple() {
        macosEnabled = true
        iosEnabled = true
        ipadosEnabled = true
    }

    /**
     * Enables all server/backend-capable targets (JVM, Windows, macOS, Linux, NodeJS).
     */
    open fun allServer() {
        jvmEnabled = true
        windowsEnabled = true
        macosEnabled = true
        linuxEnabled = true
        nodejsEnabled = true
    }

    /**
     * Enables every supported KNode target across server, mobile, and web.
     */
    open fun all() {
        allServer()
        androidEnabled = true
        iosEnabled = true
        ipadosEnabled = true
        webEnabled = true
    }

    /**
     * Returns true if at least one backend target has been enabled.
     */
    open fun hasAnyEnabled(): Boolean =
        jvmEnabled || windowsEnabled || macosEnabled || linuxEnabled ||
            androidEnabled || iosEnabled || ipadosEnabled || webEnabled || nodejsEnabled

    /**
     * Returns true when both browser Web and NodeJS JS/Wasm targets are enabled concurrently,
     * requiring disambiguated target names (`jsWeb`/`jsNode` and `wasmJsWeb`/`wasmJsNode`).
     */
    open fun requiresDualWebAndNodeDisambiguation(): Boolean =
        webEnabled && nodejsEnabled

    /**
     * Lists concrete [KNodeTargetScope] entries enabled by this configuration.
     */
    open fun enabledTargetScopes(): List<KNodeTargetScope> = buildList {
        if (jvmEnabled) add(KNodeTargetScope.JVM)
        if (windowsEnabled) add(KNodeTargetScope.WINDOWS)
        if (macosEnabled) add(KNodeTargetScope.MACOS)
        if (linuxEnabled) add(KNodeTargetScope.LINUX)
        if (androidEnabled) add(KNodeTargetScope.ANDROID)
        if (iosEnabled) add(KNodeTargetScope.IOS)
        if (ipadosEnabled) add(KNodeTargetScope.IPADOS)
        if (webEnabled) add(KNodeTargetScope.WEB)
        if (nodejsEnabled) add(KNodeTargetScope.NODEJS)
    }

    /**
     * Returns structured descriptors for each enabled backend target.
     */
    open fun describeEnabledTargets(): List<KNodeTargetBackendDescriptor> {
        val disambiguateJs = requiresDualWebAndNodeDisambiguation()
        return buildList {
            if (jvmEnabled) {
                add(
                    KNodeTargetBackendDescriptor(
                        id = "jvm",
                        scope = KNodeTargetScope.JVM,
                        displayName = if (desktopJvmEnabled) "JVM (Desktop + Standard)" else "JVM",
                        kotlinTargetNames = listOf("jvm")
                    )
                )
            }
            if (androidEnabled) {
                add(
                    KNodeTargetBackendDescriptor(
                        id = "android",
                        scope = KNodeTargetScope.ANDROID,
                        displayName = "Android",
                        kotlinTargetNames = listOf("android")
                    )
                )
            }
            if (windowsEnabled) {
                val konan = buildList {
                    if (windowsX64) add("mingwX64")
                    if (windowsArm64) add("mingwArm64")
                    if (windowsX32) add("mingwX86")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "windows",
                        scope = KNodeTargetScope.WINDOWS,
                        displayName = "Windows Native",
                        kotlinTargetNames = konan,
                        konanTargets = konan,
                        supportsDynamicSharedLibraries = true
                    )
                )
            }
            if (macosEnabled) {
                val konan = buildList {
                    if (macosArm64) add("macosArm64")
                    if (macosX64) add("macosX64")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "macos",
                        scope = KNodeTargetScope.MACOS,
                        displayName = "macOS Native",
                        kotlinTargetNames = konan,
                        konanTargets = konan,
                        supportsDynamicSharedLibraries = true
                    )
                )
            }
            if (linuxEnabled) {
                val konan = buildList {
                    if (linuxX64) add("linuxX64")
                    if (linuxArm64) add("linuxArm64")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "linux",
                        scope = KNodeTargetScope.LINUX,
                        displayName = "Linux Native",
                        kotlinTargetNames = konan,
                        konanTargets = konan,
                        supportsDynamicSharedLibraries = true
                    )
                )
            }
            if (iosEnabled) {
                val konan = buildList {
                    if (iosArm64) add("iosArm64")
                    if (iosSimulatorArm64) add("iosSimulatorArm64")
                    if (iosX64) add("iosX64")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "ios",
                        scope = KNodeTargetScope.IOS,
                        displayName = "iOS",
                        kotlinTargetNames = konan,
                        konanTargets = konan
                    )
                )
            }
            if (ipadosEnabled) {
                val konan = buildList {
                    if (iosArm64) add("iosArm64")
                    if (iosSimulatorArm64) add("iosSimulatorArm64")
                    if (iosX64) add("iosX64")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "ipados",
                        scope = KNodeTargetScope.IPADOS,
                        displayName = "iPadOS",
                        kotlinTargetNames = konan,
                        konanTargets = konan
                    )
                )
            }
            if (webEnabled) {
                val targets = buildList {
                    if (jsWebEnabled) add(if (disambiguateJs) "jsWeb" else "js")
                    if (wasmJsWebEnabled) add(if (disambiguateJs) "wasmJsWeb" else "wasmJs")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "web",
                        scope = KNodeTargetScope.WEB,
                        displayName = "Web Browser (JS / WasmJs)",
                        kotlinTargetNames = targets
                    )
                )
            }
            if (nodejsEnabled) {
                val targets = buildList {
                    if (jsNodeEnabled) add(if (disambiguateJs) "jsNode" else "js")
                    if (wasmJsNodeEnabled) add(if (disambiguateJs) "wasmJsNode" else "wasmJs")
                }
                add(
                    KNodeTargetBackendDescriptor(
                        id = "nodejs",
                        scope = KNodeTargetScope.NODEJS,
                        displayName = "Node.js (JS / WasmJs)",
                        kotlinTargetNames = targets
                    )
                )
            }
        }
    }

    /**
     * Copies flags from another [KNodeBackendsConfig] instance.
     */
    open fun copyFrom(other: KNodeBackendsConfig) {
        jvmEnabled = other.jvmEnabled
        desktopJvmEnabled = other.desktopJvmEnabled
        windowsEnabled = other.windowsEnabled
        macosEnabled = other.macosEnabled
        linuxEnabled = other.linuxEnabled
        androidEnabled = other.androidEnabled
        iosEnabled = other.iosEnabled
        ipadosEnabled = other.ipadosEnabled
        webEnabled = other.webEnabled
        nodejsEnabled = other.nodejsEnabled
        windowsX64 = other.windowsX64
        windowsArm64 = other.windowsArm64
        windowsX32 = other.windowsX32
        linuxX64 = other.linuxX64
        linuxArm64 = other.linuxArm64
        macosArm64 = other.macosArm64
        macosX64 = other.macosX64
        iosArm64 = other.iosArm64
        iosSimulatorArm64 = other.iosSimulatorArm64
        iosX64 = other.iosX64
        jsWebEnabled = other.jsWebEnabled
        wasmJsWebEnabled = other.wasmJsWebEnabled
        jsNodeEnabled = other.jsNodeEnabled
        wasmJsNodeEnabled = other.wasmJsNodeEnabled
        androidMinSdk = other.androidMinSdk
        androidCompileSdk = other.androidCompileSdk
        androidTargetSdk = other.androidTargetSdk
    }
}
