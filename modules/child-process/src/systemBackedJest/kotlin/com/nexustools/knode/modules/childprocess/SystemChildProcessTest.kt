package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeSpawnOptions

@JestSuite("SystemChildProcess")
val systemChildProcessSuite = jestSuite("SystemChildProcess") {
    describe("SystemChildProcess") {
        it("unstartedIpcProcessRejectsSendAndDisposesIdempotently") {
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                val ipcProc = ChildProcess("noop", emptyList(), KNodeSpawnOptions(), ipcEnabled = true)
                expect(ipcProc.pid).toBeNull()
                expect(ipcProc.stdin).toBeNotNull()
                expect(ipcProc.stdout).toBeNotNull()
                expect(ipcProc.stderr).toBeNotNull()
                expect(ipcProc.killed).toBe(false)
                expect(ipcProc.exitCode).toBeNull()
                expect(ipcProc.signalCode).toBeNull()
                expect(ipcProc.connected).toBe(false)
                expect(ipcProc.isDisposed).toBe(false)
                expect(ipcProc.kill("SIGTERM")).toBe(false)
                ipcProc.disconnect()
                ipcProc.ref()
                ipcProc.unref()
                expect(KNodeChildProcessModuleImpl.openProcessIpcChannel()).toBeNull()

                var missingChanErr: KNodeException? = null
                try {
                    ipcProc.send("ipc-ping")
                } catch (err: KNodeException) {
                    missingChanErr = err
                }
                expect(missingChanErr?.code).toBe("ERR_IPC_CHANNEL_CLOSED")

                var stdinErrCode: String? = null
                loop.withCurrent {
                    ipcProc.stdin!!.onError { err -> stdinErrCode = (err as? KNodeException)?.code }
                    ipcProc.stdin!!.write(KNodeBuffer.from("no-handle"))
                    ipcProc.stdin!!.end().catchError { }
                }
                loop.run()
                expect(stdinErrCode).toBe("ERR_STREAM_DESTROYED")

                ipcProc.dispose()
                expect(ipcProc.isDisposed).toBe(true)
                ipcProc.dispose()

                // Pre-aborted AbortSignal skips spawning and emits error + close
                val preAborted = KNodeAbortController()
                preAborted.abort(KNodeException("pre-aborted", code = "ABORT_ERR"))
                var abortErrCode: String? = null
                var abortClosed = false
                loop.withCurrent {
                    val abortedProc = ChildProcess("nonexistent-cmd", emptyList(), KNodeSpawnOptions(signal = preAborted.signal))
                    abortedProc.onSpawn { }
                    abortedProc.onExit { _, _ -> }
                    abortedProc.onMessage { }
                    abortedProc.onDisconnect { }
                    abortedProc.onError { err -> abortErrCode = (err as? KNodeException)?.code }
                    abortedProc.onClose { _, _ -> abortClosed = true }
                    abortedProc.start()
                }
                loop.run()
                expect(abortErrCode).toBe("ABORT_ERR")
                expect(abortClosed).toBe(true)
            } finally {
                KNodeEventLoop.setCurrent(prev)
            }
        }
    }
}
