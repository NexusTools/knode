package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.desktop.windows.Win32DesktopRuntime

internal actual fun installChildProcessTestRuntime() {
    Win32DesktopRuntime.install()
}
