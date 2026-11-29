package com.nexustools.knode.gradle

/**
 * Application identity and packaging defaults used for native binary naming, Android companion builds,
 * and generated runtime bootstrap entrypoints.
 */
open class KNodeAppConfig {
    open var appId: String = "com.example.knodeapp"
    open var appName: String = "KNode App"
    open var appVersion: String = "1.0.0"
    open var baseName: String = "knodeApp"
    open var entryPoint: String = "main"
    open var generatedPackageName: String = ""
    open var description: String = ""
    open var vendor: String = ""

    /**
     * Resolves an effective generated package name defaulting to [appId] plus `.generated`.
     */
    open fun resolveGeneratedPackageName(): String {
        val explicit = generatedPackageName.trim()
        if (explicit.isNotEmpty()) return explicit
        val sanitizedAppId = appId.trim().ifEmpty { "com.nexustools.knode.app" }
        return "$sanitizedAppId.generated"
    }
}
