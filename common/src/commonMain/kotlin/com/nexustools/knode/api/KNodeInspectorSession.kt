package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise

/**
 * CDP inspector session created by `inspector.createSession`.
 */
interface KNodeInspectorSession : KNodeDisposable {
    fun connect()
    fun disconnect()
    fun post(method: String, paramsJson: String? = null): KNodePromise<String?>
    fun onNotification(listener: (method: String, paramsJson: String?) -> Unit): KNodeDisposable
}
