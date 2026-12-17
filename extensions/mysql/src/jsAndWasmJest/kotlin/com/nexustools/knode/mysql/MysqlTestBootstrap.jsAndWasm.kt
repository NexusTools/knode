package com.nexustools.knode.mysql

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime

internal actual fun ensureMysqlTestRuntime() {
    KNodeNodeJsRuntime.install()
}
