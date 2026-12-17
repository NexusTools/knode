package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.jvm.KNodeJvmRuntime

internal actual fun installChildProcessTestRuntime() {
    KNodeJvmRuntime.install()
}
