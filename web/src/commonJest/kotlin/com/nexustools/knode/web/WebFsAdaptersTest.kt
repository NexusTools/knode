@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.promise.KNodePromise
import kotlin.js.ExperimentalWasmJsInterop

@JestSuite("WebFsAdapters")
val webFsAdaptersSuite = jestSuite("WebFsAdapters") {
    describe("WebFsAdapters") {
        it("deferredOpfsReadableDelegatesStateAndRespectsPreResolutionPauseAndDispose") {
            val resolvers = KNodePromise.withResolvers<KNodeReadable>()
            val deferred = WebFsModule.DeferredOpfsReadable(resolvers.promise)

            // Pre-resolution defaults
            expect(deferred.isReadable).toBe(true)
            expect(deferred.isPaused).toBe(true)
            expect(deferred.isEnded).toBe(false)
            expect(deferred.bytesRead).toBe(0L)
            expect(deferred.isDisposed).toBe(false)

            deferred.byteOrder = KNodeByteOrder.BIG_ENDIAN
            expect(deferred.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)
            deferred.pause()
            expect(deferred.isPaused).toBe(true)
            deferred.resume()
            expect(deferred.isPaused).toBe(false)
            deferred.pause()
            expect(deferred.isPaused).toBe(true)

            val cancelledBeforeResolve = deferred.onData { }
            cancelledBeforeResolve.dispose()
            expect(cancelledBeforeResolve.isDisposed).toBe(true)

            val backing = WebMemoryReadable(KNodeBuffer.from("hello-opfs"))
            resolvers.resolve(backing)
            // Drain microtasks via a pending .then() promise
            KNodePromise.resolve(Unit).then { Unit }.await()

            // Delegated properties now reflect backing stream
            expect(deferred.isPaused).toBe(true)
            expect(deferred.isReadable).toBe(true)
            expect(deferred.isEnded).toBe(false)
            expect(backing.byteOrder).toBe(KNodeByteOrder.BIG_ENDIAN)

            val chunk = deferred.read(5).await()
            expect(chunk?.toString()).toBe("hello")
            expect(deferred.bytesRead).toBe(5L)
            expect(backing.bytesRead).toBe(5L)

            deferred.unshift(KNodeBuffer.from("!"))
            val rest = deferred.readAll().await()
            expect(rest.toString()).toBe("!-opfs")
            expect(deferred.isEnded).toBe(true)
            expect(deferred.isReadable).toBe(false)

            deferred.close().await()
            expect(deferred.isDisposed).toBe(true)
            expect(backing.isDisposed).toBe(true)

            // Rejected delegate sets isReadable=false and delivers onError
            val errResolvers = KNodePromise.withResolvers<KNodeReadable>()
            val failed = WebFsModule.DeferredOpfsReadable(errResolvers.promise)
            var capturedErr: Throwable? = null
            failed.onError { capturedErr = it }
            errResolvers.reject(KNodeSystemException("ENOENT", -2, "open", path = "/missing"))
            KNodePromise.resolve(Unit).then { Unit }.await()
            expect(failed.isReadable).toBe(false)
            expect((capturedErr as? KNodeSystemException)?.code).toBe("ENOENT")

            // Pre-resolution dispose() propagates to resolved stream
            val lateResolvers = KNodePromise.withResolvers<KNodeReadable>()
            val preDisposed = WebFsModule.DeferredOpfsReadable(lateResolvers.promise)
            preDisposed.dispose()
            expect(preDisposed.isDisposed).toBe(true)
            val lateBacking = WebMemoryReadable(KNodeBuffer.from("ignored"))
            lateResolvers.resolve(lateBacking)
            KNodePromise.resolve(Unit).then { Unit }.await()
            expect(lateBacking.isDisposed).toBe(true)
        }

        it("opfsFileHandleSyncSupportsFlushRejectsUnsupportedAndChecksClosedEbadf") {
            val fs = WebFsModule()

            // 1. Standard FileSystemFileHandle without flush() rejects with KNodeUnsupportedCapabilityException
            val noFlushHandle = WebPlatformBridge.newObject()
            val fhUnsupported = fs.OpfsFileHandle(10, noFlushHandle)
            var unsupportedEx: KNodeUnsupportedCapabilityException? = null
            try {
                fhUnsupported.sync().await()
            } catch (err: KNodeUnsupportedCapabilityException) {
                unsupportedEx = err
            }
            expect(unsupportedEx).toBeNotNull()
            expect(unsupportedEx!!.capability).toBe("fs.FileHandle.sync")
            expect(fhUnsupported.datasync()).rejects.toThrow(KNodeUnsupportedCapabilityException::class)

            // 2. SyncAccessHandle with synchronous flush() succeeds
            var syncFlushCalls = 0
            val syncFlushHandle = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(syncFlushHandle, "flush", WebPlatformBridge.fn0 { syncFlushCalls++ })
            val fhSync = fs.OpfsFileHandle(11, syncFlushHandle)
            fhSync.sync().await()
            fhSync.datasync().await()
            expect(syncFlushCalls).toBe(2)

            // 3. Handle with Promise-returning flush() awaits Promise and succeeds
            var asyncFlushCalls = 0
            val asyncFlushHandle = WebPlatformBridge.newObject()
            WebPlatformBridge.setProp(
                asyncFlushHandle,
                "flush",
                WebPlatformBridge.fn1Ret {
                    asyncFlushCalls++
                    WebPlatformBridge.knodeToJsPromise(KNodePromise.resolve(Unit))
                }
            )
            val fhAsync = fs.OpfsFileHandle(12, asyncFlushHandle)
            fhAsync.sync().await()
            expect(asyncFlushCalls).toBe(1)

            // 4. Closed / disposed handle rejects with EBADF
            fhSync.close().await()
            expect(fhSync.isDisposed).toBe(true)
            var syncEbadf: KNodeSystemException? = null
            try {
                fhSync.sync().await()
            } catch (err: KNodeSystemException) {
                syncEbadf = err
            }
            expect(syncEbadf).toBeNotNull()
            expect(syncEbadf!!.code).toBe("EBADF")

            var datasyncEbadf: KNodeSystemException? = null
            try {
                fhSync.datasync().await()
            } catch (err: KNodeSystemException) {
                datasyncEbadf = err
            }
            expect(datasyncEbadf).toBeNotNull()
            expect(datasyncEbadf!!.code).toBe("EBADF")

            var readEbadf: KNodeSystemException? = null
            try {
                fhSync.readFile().await()
            } catch (err: KNodeSystemException) {
                readEbadf = err
            }
            expect(readEbadf).toBeNotNull()
            expect(readEbadf!!.code).toBe("EBADF")

            var statEbadf: KNodeSystemException? = null
            try {
                fhSync.stat().await()
            } catch (err: KNodeSystemException) {
                statEbadf = err
            }
            expect(statEbadf).toBeNotNull()
            expect(statEbadf!!.code).toBe("EBADF")
        }
    }
}
