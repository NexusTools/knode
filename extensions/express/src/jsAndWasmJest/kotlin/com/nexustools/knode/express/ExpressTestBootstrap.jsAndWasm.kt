package com.nexustools.knode.express

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime

internal actual fun ensureExpressTestRuntime() {
    KNodeNodeJsRuntime.install()
}
