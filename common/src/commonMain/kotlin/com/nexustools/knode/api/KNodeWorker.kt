package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.promise.KNodePromise

/**
 * Background worker thread handle created by `worker_threads.createWorker`.
 */
interface KNodeWorker : KNodeDisposable {
    val threadId: Int
    val stdin: KNodeWritable?
    val stdout: KNodeReadable
    val stderr: KNodeReadable

    fun postMessage(value: Any?)
    fun terminate(): KNodePromise<Int>
    fun ref(): KNodeWorker
    fun unref(): KNodeWorker

    fun onMessage(listener: (Any?) -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onExit(listener: (exitCode: Int) -> Unit): KNodeDisposable
    fun onOnline(listener: () -> Unit): KNodeDisposable
}
