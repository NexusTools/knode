package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.modules.childprocess.KNodeChildProcessModuleImpl
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel

internal object AntigravityProcessHelper {
    private const val LF_BYTE: Byte = 0x0A
    private const val CR_BYTE: Byte = 0x0D

    private sealed class ProcEvent {
        class StdoutChunk(val bytes: ByteArray) : ProcEvent()
        class StderrChunk(val bytes: ByteArray) : ProcEvent()
        class Closed(val exitCode: Int?, val signal: String?) : ProcEvent()
        class Error(val error: Throwable) : ProcEvent()
        data object Aborted : ProcEvent()
    }

    fun childProcessModule(): KNodeChildProcessModule =
        (KNodeModuleRegistry.getOrNull(KNodeModuleId.CHILD_PROCESS) as? KNodeChildProcessModule)
            ?: KNodeChildProcessModuleImpl

    suspend fun spawnAndStreamLines(
        childProcess: KNodeChildProcessModule,
        command: String,
        args: List<String>,
        stdinPayload: String? = null,
        cwd: String? = null,
        signal: KNodeAbortSignal? = null,
        onLine: suspend (String) -> Unit
    ) {
        if (signal?.aborted == true) return
        val proc = childProcess.spawn(
            command = command,
            args = args,
            options = KNodeSpawnOptions(
                cwd = cwd,
                windowsHide = true,
                signal = signal
            )
        )

        val channel = Channel<ProcEvent>(Channel.UNLIMITED)
        val disposables = ArrayList<KNodeDisposable>()
        val stderrBuffer = StringBuilder()

        try {
            if (signal != null) {
                disposables += signal.addAbortListener {
                    proc.kill("SIGTERM")
                    channel.trySend(ProcEvent.Aborted)
                    channel.close()
                }
            }
            proc.stdout?.let { stdout ->
                disposables += stdout.onData { buf ->
                    if (buf.length > 0) {
                        channel.trySend(ProcEvent.StdoutChunk(buf.toByteArray()))
                    }
                }
                stdout.resume()
            }
            proc.stderr?.let { stderr ->
                disposables += stderr.onData { buf ->
                    if (buf.length > 0) {
                        channel.trySend(ProcEvent.StderrChunk(buf.toByteArray()))
                    }
                }
                stderr.resume()
            }
            disposables += proc.onError { err ->
                channel.trySend(ProcEvent.Error(err))
                channel.close()
            }
            disposables += proc.onClose { code, sig ->
                channel.trySend(ProcEvent.Closed(code, sig))
                channel.close()
            }

            if (stdinPayload != null) {
                val stdin = proc.stdin
                    ?: throw KNodeException("Subprocess '$command' has no writable stdin", code = "ERR_PROCESS_STDIN")
                stdin.write(KNodeBuffer.from(stdinPayload))
                stdin.end(null).await()
            }

            var lineBuffer = ByteArray(4096)
            var lineBufferLen = 0
            var exitCode: Int? = null
            var exitSignal: String? = null

            for (ev in channel) {
                when (ev) {
                    is ProcEvent.StdoutChunk -> {
                        val incoming = ev.bytes
                        if (lineBufferLen + incoming.size > lineBuffer.size) {
                            var newCap = lineBuffer.size * 2
                            while (newCap < lineBufferLen + incoming.size) newCap *= 2
                            lineBuffer = lineBuffer.copyOf(newCap)
                        }
                        incoming.copyInto(lineBuffer, destinationOffset = lineBufferLen)
                        lineBufferLen += incoming.size

                        var start = 0
                        var idx = 0
                        while (idx < lineBufferLen) {
                            if (lineBuffer[idx] == LF_BYTE) {
                                val end = if (idx > start && lineBuffer[idx - 1] == CR_BYTE) idx - 1 else idx
                                onLine(lineBuffer.decodeToString(start, end))
                                start = idx + 1
                            }
                            idx++
                        }
                        if (start > 0) {
                            val remaining = lineBufferLen - start
                            if (remaining > 0) {
                                lineBuffer.copyInto(lineBuffer, destinationOffset = 0, startIndex = start, endIndex = lineBufferLen)
                            }
                            lineBufferLen = remaining
                        }
                    }
                    is ProcEvent.StderrChunk -> stderrBuffer.append(ev.bytes.decodeToString())
                    is ProcEvent.Error -> throw KNodeException(
                        "Failed running '$command': ${ev.error.message}",
                        ev.error,
                        code = "ERR_ANTIGRAVITY_SUBPROCESS"
                    )
                    is ProcEvent.Closed -> {
                        exitCode = ev.exitCode
                        exitSignal = ev.signal
                    }
                    ProcEvent.Aborted -> return
                }
            }

            if (lineBufferLen > 0) {
                val end = if (lineBuffer[lineBufferLen - 1] == CR_BYTE) lineBufferLen - 1 else lineBufferLen
                val tail = lineBuffer.decodeToString(0, end)
                if (tail.isNotEmpty()) onLine(tail)
            }

            if (signal?.aborted != true && exitCode != null && exitCode != 0) {
                val errSuffix = stderrBuffer.toString().trim()
                throw KNodeException(
                    "Subprocess '$command' exited with code $exitCode${if (errSuffix.isNotEmpty()) ": $errSuffix" else ""}",
                    code = "ERR_ANTIGRAVITY_SUBPROCESS_EXIT_$exitCode"
                )
            }
            if (signal?.aborted != true && exitSignal != null && exitCode == null) {
                throw KNodeException(
                    "Subprocess '$command' terminated by signal $exitSignal",
                    code = "ERR_ANTIGRAVITY_SUBPROCESS_SIGNAL"
                )
            }
        } catch (err: Throwable) {
            if (err is CancellationException || err is Error) {
                proc.kill("SIGTERM")
                throw err
            }
            if (err is KNodeException) throw err
            throw KNodeException("Subprocess '$command' failed: ${err.message}", err, code = "ERR_ANTIGRAVITY_SUBPROCESS")
        } finally {
            for (d in disposables) d.dispose()
        }
    }
}
