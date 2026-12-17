package com.nexustools.knode.location

import com.nexustools.knode.location.apple.AppleCoreLocationProvider

/**
 * macOS (`macosArm64` / `macosX64`) [com.nexustools.knode.location.LocationProvider] backed by `CoreLocation`.
 */
internal class MacosLocationProvider : AppleCoreLocationProvider(backendId = "macos-corelocation")

internal actual fun createPlatformLocationProvider(): LocationProvider = MacosLocationProvider()
