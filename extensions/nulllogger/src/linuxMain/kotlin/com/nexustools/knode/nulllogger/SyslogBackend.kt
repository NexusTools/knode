package com.nexustools.knode.nulllogger

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.set
import platform.posix.LOG_CRIT
import platform.posix.LOG_DEBUG
import platform.posix.LOG_ERR
import platform.posix.LOG_INFO
import platform.posix.LOG_PID
import platform.posix.LOG_USER
import platform.posix.LOG_WARNING
import platform.posix.closelog
import platform.posix.openlog
import platform.posix.syslog
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.ref.createCleaner

@OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)
internal class SyslogBackend(
    private val ident: String = "knode",
    private val syslogSink: ((Int, String) -> Unit)? = null,
    private val format: NullLoggerFormat = NullLoggerFormat.default()
) : NullLoggerBackend {
    private class NativeIdentState {
        val lock = KNodePlatformLock()
        var identPointer: CPointer<ByteVar>? = null
        var opened = false

        fun dispose() {
            lock.withLock {
                if (opened) {
                    closelog()
                    opened = false
                }
                val ptr = identPointer
                if (ptr != null) {
                    nativeHeap.free(ptr)
                    identPointer = null
                }
            }
        }
    }

    private val state = NativeIdentState()

    @Suppress("unused")
    private val cleaner = createCleaner(state) { it.dispose() }

    override val id: String = ID

    internal val hasPersistentIdent: Boolean
        get() = state.lock.withLock { state.identPointer != null }

    override fun log(level: LoggerLevel, scopes: List<Any>, messages: List<Any?>) {
        if (level.value < NullLogger.minLevel().value) return
        val priority = mapPriority(level)
        val scopePart = format.formatScopes(scopes)
        val msgPart = format.formatMessages(messages, colors = false)
        val payload = when {
            scopePart.isNotEmpty() && msgPart.isNotEmpty() -> "$scopePart $msgPart"
            scopePart.isNotEmpty() -> scopePart
            else -> msgPart
        }
        val sink = syslogSink
        if (sink != null) {
            sink(priority, payload)
        } else {
            state.lock.withLock {
                if (!state.opened) {
                    val utf8 = ident.encodeToByteArray()
                    val persistentIdent = nativeHeap.allocArray<ByteVar>(utf8.size + 1)
                    for (i in utf8.indices) {
                        persistentIdent[i] = utf8[i]
                    }
                    persistentIdent[utf8.size] = 0
                    state.identPointer = persistentIdent
                    openlog(persistentIdent, LOG_PID, LOG_USER)
                    state.opened = true
                }
            }
            syslog(priority, "%s", payload)
        }
    }

    internal fun close() {
        state.dispose()
    }

    internal fun mapPriority(level: LoggerLevel): Int {
        val severity = when (level) {
            LoggerLevel.GEARS, LoggerLevel.DEBUGGING -> LOG_DEBUG
            LoggerLevel.PERFORMANCE, LoggerLevel.TIMER, LoggerLevel.INFORMATION -> LOG_INFO
            LoggerLevel.WARNING -> LOG_WARNING
            LoggerLevel.ERROR -> LOG_ERR
            LoggerLevel.FATAL -> LOG_CRIT
        }
        return LOG_USER or severity
    }

    companion object {
        const val ID: String = "syslog"
    }
}
