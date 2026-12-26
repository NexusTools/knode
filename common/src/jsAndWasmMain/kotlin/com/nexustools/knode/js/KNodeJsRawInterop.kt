@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.js

import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny

@KNodeInternalNativeSpi
fun rawJsObjectOrNull(value: Any?): JsAny? =
    KNodeJsInterop.extractNativeJsObjectOrNull(value)
