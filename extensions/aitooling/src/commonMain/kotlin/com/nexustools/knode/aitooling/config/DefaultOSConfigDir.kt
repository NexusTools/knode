package com.nexustools.knode.aitooling.config

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeOsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.runtime.KNodeProcess

/**
 * Returns the standard OS user configuration directory for [appName], matching `@nexustools/aitooling`.
 */
fun getDefaultOSConfigDir(
    appName: String = "AICore",
    osModule: KNodeOsModule = KNodeModuleAccess.os(),
    pathModule: KNodePathModule = KNodeModuleAccess.path(),
    env: Map<String, String> = KNodeProcess.env
): String {
    val platform = osModule.platform()
    return when (platform) {
        "win32" -> {
            val base = env["APPDATA"]?.takeIf { it.isNotBlank() }
                ?: pathModule.join(
                    env["USERPROFILE"]?.takeIf { it.isNotBlank() } ?: osModule.homedir(),
                    "AppData",
                    "Roaming"
                )
            pathModule.join(base, appName)
        }
        "darwin" -> {
            val home = env["HOME"]?.takeIf { it.isNotBlank() } ?: osModule.homedir()
            pathModule.join(home, "Library", "Application Support", appName)
        }
        else -> {
            val base = env["XDG_CONFIG_HOME"]?.takeIf { it.isNotBlank() }
                ?: pathModule.join(
                    env["HOME"]?.takeIf { it.isNotBlank() } ?: osModule.homedir(),
                    ".config"
                )
            pathModule.join(base, appName.lowercase())
        }
    }
}
