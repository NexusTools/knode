package com.nexustools.knode.modules.childprocess

internal actual fun isNodeJsChildProcessTestRuntime(): Boolean =
    js("typeof globalThis.window === 'undefined' && typeof globalThis.WorkerGlobalScope === 'undefined' && typeof globalThis.process !== 'undefined' && Boolean(globalThis.process && globalThis.process.versions && globalThis.process.versions.node)") as Boolean
