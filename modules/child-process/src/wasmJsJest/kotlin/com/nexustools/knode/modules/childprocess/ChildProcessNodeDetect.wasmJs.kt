@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.nexustools.knode.modules.childprocess

import kotlin.JsFun
import kotlin.js.ExperimentalWasmJsInterop

@JsFun("() => typeof globalThis.window === 'undefined' && typeof globalThis.WorkerGlobalScope === 'undefined' && typeof globalThis.process !== 'undefined' && Boolean(globalThis.process && globalThis.process.versions && globalThis.process.versions.node)")
private external fun wasmIsNodeJsProcess(): Boolean

internal actual fun isNodeJsChildProcessTestRuntime(): Boolean = wasmIsNodeJsProcess()
