package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable

/**
 * Running child process handle created by `child_process.spawn` or `fork`.
 */
interface KNodeChildProcess : KNodeDisposable {
    val pid: Int?
    val stdin: KNodeWritable?
    val stdout: KNodeReadable?
    val stderr: KNodeReadable?
    val killed: Boolean
    val exitCode: Int?
    val signalCode: String?
    val connected: Boolean

    fun kill(signal: String = "SIGTERM"): Boolean
    fun send(message: Any?): Boolean
    fun disconnect()
    fun ref(): KNodeChildProcess
    fun unref(): KNodeChildProcess

    fun onSpawn(listener: () -> Unit): KNodeDisposable
    fun onExit(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable
    fun onClose(listener: (code: Int?, signal: String?) -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onMessage(listener: (Any?) -> Unit): KNodeDisposable
    fun onDisconnect(listener: () -> Unit): KNodeDisposable
}
