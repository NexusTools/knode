package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime

internal expect fun isNodeJsChildProcessTestRuntime(): Boolean

internal actual fun installChildProcessTestRuntime() {
    if (isNodeJsChildProcessTestRuntime()) {
        KNodeNodeJsRuntime.install()
    }
}
