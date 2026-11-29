package com.nexustools.knode.gradle

/**
 * Target platform and intermediate hierarchy scopes supported by KNode builds and extensions.
 */
enum class KNodeTargetScope(
    val id: String,
    val sourceSetName: String,
    val isConcreteTarget: Boolean = true,
    val isNative: Boolean = false,
    val isDesktop: Boolean = false,
    val isMobile: Boolean = false,
    val isApple: Boolean = false,
    val isServerCompatible: Boolean = false
) {
    COMMON(
        id = "common",
        sourceSetName = "commonMain",
        isConcreteTarget = false,
        isServerCompatible = true
    ),
    SYSTEM_COMMON(
        id = "systemCommon",
        sourceSetName = "systemMain",
        isConcreteTarget = false,
        isServerCompatible = true
    ),
    JVM_COMMON(
        id = "jvmCommon",
        sourceSetName = "jvmAndAndroidMain",
        isConcreteTarget = false,
        isServerCompatible = true
    ),
    DESKTOP_COMMON(
        id = "desktopCommon",
        sourceSetName = "desktopCommonMain",
        isConcreteTarget = false,
        isDesktop = true,
        isServerCompatible = true
    ),
    NATIVE_DESKTOP_COMMON(
        id = "nativeDesktopCommon",
        sourceSetName = "nativeDesktopMain",
        isConcreteTarget = false,
        isNative = true,
        isDesktop = true,
        isServerCompatible = true
    ),
    APPLE_COMMON(
        id = "appleCommon",
        sourceSetName = "appleMain",
        isConcreteTarget = false,
        isNative = true,
        isApple = true
    ),
    IOS_COMMON(
        id = "iosCommon",
        sourceSetName = "iosMain",
        isConcreteTarget = false,
        isNative = true,
        isMobile = true,
        isApple = true
    ),
    MOBILE_COMMON(
        id = "mobileCommon",
        sourceSetName = "mobileCommonMain",
        isConcreteTarget = false,
        isMobile = true
    ),
    WEB_COMMON(
        id = "webCommon",
        sourceSetName = "jsAndWasmMain",
        isConcreteTarget = false
    ),
    JVM(
        id = "jvm",
        sourceSetName = "jvmMain",
        isServerCompatible = true
    ),
    ANDROID(
        id = "android",
        sourceSetName = "androidMain",
        isMobile = true
    ),
    WINDOWS(
        id = "windows",
        sourceSetName = "mingwMain",
        isNative = true,
        isDesktop = true,
        isServerCompatible = true
    ),
    MACOS(
        id = "macos",
        sourceSetName = "macosMain",
        isNative = true,
        isDesktop = true,
        isApple = true,
        isServerCompatible = true
    ),
    LINUX(
        id = "linux",
        sourceSetName = "linuxMain",
        isNative = true,
        isDesktop = true,
        isServerCompatible = true
    ),
    IOS(
        id = "ios",
        sourceSetName = "iosMain",
        isNative = true,
        isMobile = true,
        isApple = true
    ),
    IPADOS(
        id = "ipados",
        sourceSetName = "ipadosMain",
        isNative = true,
        isMobile = true,
        isApple = true
    ),
    WEB(
        id = "web",
        sourceSetName = "webMain"
    ),
    NODEJS(
        id = "nodejs",
        sourceSetName = "nodejsMain",
        isServerCompatible = true
    );

    /**
     * Checks whether this scope matches or encompasses [other].
     */
    fun encompasses(other: KNodeTargetScope): Boolean {
        if (this == other) return true
        return when (this) {
            COMMON -> true
            SYSTEM_COMMON -> other != WEB
            JVM_COMMON -> other == JVM || other == ANDROID || other == JVM_COMMON
            DESKTOP_COMMON -> other.isDesktop
            NATIVE_DESKTOP_COMMON -> other == WINDOWS || other == MACOS || other == LINUX || other == NATIVE_DESKTOP_COMMON
            APPLE_COMMON -> other.isApple
            IOS_COMMON -> other == IOS || other == IPADOS || other == IOS_COMMON
            MOBILE_COMMON -> other.isMobile
            WEB_COMMON -> other == WEB || other == NODEJS || other == WEB_COMMON
            else -> false
        }
    }

    companion object {
        /**
         * Resolves a [KNodeTargetScope] by its [id] or enum name (case-insensitive), or throws.
         */
        fun parse(idOrName: String): KNodeTargetScope {
            val normalized = idOrName.trim()
            for (value in values()) {
                if (value.id.equals(normalized, ignoreCase = true) ||
                    value.name.equals(normalized, ignoreCase = true)
                ) {
                    return value
                }
            }
            throw IllegalArgumentException("Unknown KNode target scope: '$idOrName'")
        }
    }
}
