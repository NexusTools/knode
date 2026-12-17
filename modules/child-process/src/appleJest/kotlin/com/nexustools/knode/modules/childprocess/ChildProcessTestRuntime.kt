package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.apple.AppleRuntime

internal actual fun installChildProcessTestRuntime() {
    AppleRuntime.install()
}
