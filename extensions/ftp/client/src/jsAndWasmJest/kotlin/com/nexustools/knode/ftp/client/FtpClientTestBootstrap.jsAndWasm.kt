package com.nexustools.knode.ftp.client

import com.nexustools.knode.nodejs.KNodeNodeJsRuntime

internal actual fun ensureFtpClientTestRuntime() {
    KNodeNodeJsRuntime.install()
}
