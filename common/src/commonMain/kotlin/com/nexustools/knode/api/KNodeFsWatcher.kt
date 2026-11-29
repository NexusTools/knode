package com.nexustools.knode.api

import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeFsWatchEvent

/**
 * File-system change watcher handle returned by `fs.watch`.
 */
interface KNodeFsWatcher : KNodeDisposable {
    fun onChange(listener: (KNodeFsWatchEvent) -> Unit): KNodeDisposable
    fun onError(listener: (Throwable) -> Unit): KNodeDisposable
    fun onClose(listener: () -> Unit): KNodeDisposable
    fun ref(): KNodeFsWatcher
    fun unref(): KNodeFsWatcher
    fun close()
}
