package com.nexustools.knode.modules.os

internal expect object OsClkTckSupport {
    fun clkTckHz(): Long
}
