package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsReadStreamOptions
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.model.KNodeFsWriteStreamOptions
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("SystemFsCoverage")
val systemFsCoverageSuite = jestSuite("SystemFsCoverage") {
    describe("SystemFsCoverage") {
        it("coversFileHandleWatcherStreamsAndPromisesBranches") {
            val baseDir = try {
                KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-sys-fs-${KNodeProcess.pid}-"))
            } catch (_: KNodeUnsupportedCapabilityException) {
                return@it
            }
            val loop = KNodeEventLoop()
            val prev = KNodeEventLoop.setCurrent(loop)
            try {
                // 1. FsFileHandle full lifecycle (empty readFile, writeString, write, read, stat, truncate, sync, datasync, close, post-close)
                val emptyPath = KNodePath.join(baseDir, "empty.txt")
                KNodeFs.writeTextFileSync(emptyPath, "")
                val filePath = KNodePath.join(baseDir, "handle.txt")
                var emptyBuf: KNodeBuffer? = null
                var readBackText = ""
                var statSize = -1L
                var postCloseErr: KNodeException? = null

                loop.withCurrent {
                    KNodeFsPromises.open(emptyPath, "r").thenCompose { hEmpty ->
                        hEmpty.readFile().thenCompose { content ->
                            emptyBuf = content
                            hEmpty.close()
                        }
                    }.thenCompose {
                        KNodeFsPromises.open(filePath, "w+")
                    }.thenCompose { h ->
                        expect(h.fd >= 0).toBe(true)
                        expect(h.isDisposed).toBe(false)
                        h.writeString("hello-", encoding = KNodeBufferEncoding.UTF8).thenCompose {
                            h.write(KNodeBuffer.from("world"), 0, 5, 6L)
                        }.thenCompose {
                            h.sync()
                        }.thenCompose {
                            h.datasync()
                        }.thenCompose {
                            h.truncate(8L)
                        }.thenCompose {
                            h.stat()
                        }.thenCompose { st ->
                            statSize = st.size
                            h.readFile()
                        }.thenCompose { full ->
                            readBackText = full.toString()
                            val part = KNodeBuffer.alloc(5)
                            h.read(part, 0, 5, 0L)
                        }.thenCompose {
                            h.close()
                        }.thenCompose {
                            // Idempotent close
                            h.close()
                        }.then {
                            expect(h.isDisposed).toBe(true)
                            try {
                                h.stat()
                            } catch (err: KNodeException) {
                                postCloseErr = err
                            }
                            h.dispose()
                        }
                    }
                }
                loop.run()
                expect(emptyBuf?.length).toBe(0)
                expect(statSize).toBe(8L)
                expect(readBackText).toBe("hello-wo")
                expect(postCloseErr?.code).toBe("ERR_INVALID_STATE")

                // 2. FsWatcher: pre-aborted signal + live ref/unref + live AbortSignal close
                val preCtrl = KNodeAbortController().apply { abort() }
                val preAbortedWatcher = KNodeFs.watch(baseDir, KNodeFsWatchOptions(signal = preCtrl.signal))
                expect(preAbortedWatcher.isDisposed).toBe(true)

                val liveCtrl = KNodeAbortController()
                var watcherClosed = false
                var watchUnsupported = false
                loop.withCurrent {
                    val watcher = try {
                        KNodeFs.watch(baseDir, KNodeFsWatchOptions(persistent = true, signal = liveCtrl.signal))
                    } catch (_: KNodeUnsupportedCapabilityException) {
                        watchUnsupported = true
                        null
                    }
                    if (watcher != null) {
                        watcher.unref().ref()
                        watcher.onError { }
                        watcher.onClose { watcherClosed = true }
                        expect(watcher.isDisposed).toBe(false)
                        loop.nextTick {
                            liveCtrl.abort()
                            watcher.close()
                        }
                    }
                }
                loop.run()
                if (!watchUnsupported) {
                    expect(watcherClosed).toBe(true)
                }

                // 3. FsReadStream & FsWriteStream error + autoClose=false + unshift/pause
                var rsMissingErr: Throwable? = null
                var wsDirErr: Throwable? = null
                var noAutoCloseRead = ""
                loop.withCurrent {
                    val missingRs = KNodeFs.createReadStream(KNodePath.join(baseDir, "does-not-exist.txt"))
                    missingRs.onError { err -> rsMissingErr = err }
                    missingRs.resume()

                    val badWs = KNodeFs.createWriteStream(baseDir, KNodeFsWriteStreamOptions())
                    badWs.onError { err -> wsDirErr = err }
                    badWs.write(KNodeBuffer.from("fail"))
                    badWs.end().catchError { }

                    val rsKeep = KNodeFs.createReadStream(
                        filePath,
                        KNodeFsReadStreamOptions(highWaterMark = 4, autoClose = false, start = 0L, end = 4L)
                    )
                    rsKeep.readAll().then { buf ->
                        noAutoCloseRead = buf.toString()
                        rsKeep.dispose()
                    }
                }
                loop.run()
                expect(rsMissingErr is KNodeSystemException).toBe(true)
                expect(wsDirErr is KNodeSystemException).toBe(true)
                expect(noAutoCloseRead).toBe("hello")
            } finally {
                KNodeEventLoop.setCurrent(prev)
                KNodeFs.rmSync(baseDir, KNodeFsRmOptions(recursive = true, force = true))
            }
        }
    }
}
