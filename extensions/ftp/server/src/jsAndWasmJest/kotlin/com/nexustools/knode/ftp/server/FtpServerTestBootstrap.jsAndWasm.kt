package com.nexustools.knode.ftp.server

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime

internal actual fun ensureFtpServerTestRuntime() {
    KNodeNodeJsRuntime.install()
}
