package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.desktop.linux.LinuxDesktopRuntime

internal actual fun installChildProcessTestRuntime() {
    LinuxDesktopRuntime.install()
}
