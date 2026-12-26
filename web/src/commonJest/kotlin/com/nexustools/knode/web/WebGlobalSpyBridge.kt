package com.nexustools.knode.web

internal class WebGlobalSpyCounts {
    var setTimeoutCalls: Int = 0
    var clearTimeoutCalls: Int = 0
    var setIntervalCalls: Int = 0
    var clearIntervalCalls: Int = 0
    var queueMicrotaskCalls: Int = 0
    var jsonParseCalls: Int = 0
    var jsonStringifyCalls: Int = 0
    var atobCalls: Int = 0
    var btoaCalls: Int = 0
    var encodeUriComponentCalls: Int = 0
    var structuredCloneCalls: Int = 0
}

internal expect object WebGlobalSpyBridge {
    fun withGlobalSpies(block: (WebGlobalSpyCounts) -> Unit)

    fun isInstanceOfGlobal(value: Any, globalClassName: String): Boolean
}
