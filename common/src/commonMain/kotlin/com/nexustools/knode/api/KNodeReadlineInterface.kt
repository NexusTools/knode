package com.nexustools.knode.api

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.promise.KNodePromise

/**
 * Interactive line-oriented stream reader created by `readline.createInterface`.
 */
interface KNodeReadlineInterface : KNodeDisposable {
    val line: String
    val cursor: Int

    fun question(query: String, signal: KNodeAbortSignal? = null): KNodePromise<String>
    fun prompt(preserveCursor: Boolean = false)
    fun setPrompt(prompt: String)
    fun getPrompt(): String
    fun pause(): KNodeReadlineInterface
    fun resume(): KNodeReadlineInterface
    fun write(data: String)
    fun close()

    fun onLine(listener: (String) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
    fun onPause(listener: () -> Unit): KNodeDisposable
    fun onResume(listener: () -> Unit): KNodeDisposable
    fun onSigInt(listener: () -> Unit): KNodeDisposable
}
