@file:OptIn(ExperimentalWasmJsInterop::class)

package com.nexustools.knode.web

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.promise.KNodePromise
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.promise
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebFsAdaptersTest {
    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun deferredOpfsReadableDelegatesStateAndRespectsPreResolutionPauseAndDispose(): Promise<JsAny?> = GlobalScope.promise {
        val resolvers = KNodePromise.withResolvers<KNodeReadable>()
        val deferred = WebFsModule.DeferredOpfsReadable(resolvers.promise)

        // Pre-resolution defaults
        assertTrue(deferred.isReadable)
        assertTrue(deferred.isPaused)
        assertFalse(deferred.isEnded)
        assertEquals(0L, deferred.bytesRead)
        assertFalse(deferred.isDisposed)

        deferred.byteOrder = KNodeByteOrder.BIG_ENDIAN
        assertEquals(KNodeByteOrder.BIG_ENDIAN, deferred.byteOrder)
        deferred.pause()
        assertTrue(deferred.isPaused)
        deferred.resume()
        assertFalse(deferred.isPaused)
        deferred.pause()
        assertTrue(deferred.isPaused)

        val cancelledBeforeResolve = deferred.onData { }
        cancelledBeforeResolve.dispose()
        assertTrue(cancelledBeforeResolve.isDisposed)

        val backing = WebMemoryReadable(KNodeBuffer.from("hello-opfs"))
        resolvers.resolve(backing)
        // Drain microtasks via a pending .then() promise
        KNodePromise.resolve(Unit).then { Unit }.await()

        // Delegated properties now reflect backing stream
        assertTrue(deferred.isPaused)
        assertTrue(deferred.isReadable)
        assertFalse(deferred.isEnded)
        assertEquals(KNodeByteOrder.BIG_ENDIAN, backing.byteOrder)

        val chunk = deferred.read(5).await()
        assertEquals("hello", chunk?.toString())
        assertEquals(5L, deferred.bytesRead)
        assertEquals(5L, backing.bytesRead)

        deferred.unshift(KNodeBuffer.from("!"))
        val rest = deferred.readAll().await()
        assertEquals("!-opfs", rest.toString())
        assertTrue(deferred.isEnded)
        assertFalse(deferred.isReadable)

        deferred.close().await()
        assertTrue(deferred.isDisposed)
        assertTrue(backing.isDisposed)

        // Rejected delegate sets isReadable=false and delivers onError
        val errResolvers = KNodePromise.withResolvers<KNodeReadable>()
        val failed = WebFsModule.DeferredOpfsReadable(errResolvers.promise)
        var capturedErr: Throwable? = null
        failed.onError { capturedErr = it }
        errResolvers.reject(KNodeSystemException("ENOENT", -2, "open", path = "/missing"))
        KNodePromise.resolve(Unit).then { Unit }.await()
        assertFalse(failed.isReadable)
        assertEquals("ENOENT", (capturedErr as? KNodeSystemException)?.code)

        // Pre-resolution dispose() propagates to resolved stream
        val lateResolvers = KNodePromise.withResolvers<KNodeReadable>()
        val preDisposed = WebFsModule.DeferredOpfsReadable(lateResolvers.promise)
        preDisposed.dispose()
        assertTrue(preDisposed.isDisposed)
        val lateBacking = WebMemoryReadable(KNodeBuffer.from("ignored"))
        lateResolvers.resolve(lateBacking)
        KNodePromise.resolve(Unit).then { Unit }.await()
        assertTrue(lateBacking.isDisposed)
        null
    }

    @OptIn(DelicateCoroutinesApi::class)
    @Test
    fun opfsFileHandleSyncSupportsFlushRejectsUnsupportedAndChecksClosedEbadf(): Promise<JsAny?> = GlobalScope.promise {
        val fs = WebFsModule()

        // 1. Standard FileSystemFileHandle without flush() rejects with KNodeUnsupportedCapabilityException
        val noFlushHandle = WebPlatformBridge.newObject()
        val fhUnsupported = fs.OpfsFileHandle(10, noFlushHandle)
        val unsupportedEx = assertFailsWith<KNodeUnsupportedCapabilityException> {
            fhUnsupported.sync().await()
        }
        assertEquals("fs.FileHandle.sync", unsupportedEx.capability)
        assertFailsWith<KNodeUnsupportedCapabilityException> {
            fhUnsupported.datasync().await()
        }

        // 2. SyncAccessHandle with synchronous flush() succeeds
        var syncFlushCalls = 0
        val syncFlushHandle = WebPlatformBridge.newObject()
        WebPlatformBridge.setProp(syncFlushHandle, "flush", WebPlatformBridge.fn0 { syncFlushCalls++ })
        val fhSync = fs.OpfsFileHandle(11, syncFlushHandle)
        fhSync.sync().await()
        fhSync.datasync().await()
        assertEquals(2, syncFlushCalls)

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
        assertEquals(1, asyncFlushCalls)

        // 4. Closed / disposed handle rejects with EBADF
        fhSync.close().await()
        assertTrue(fhSync.isDisposed)
        val syncEbadf = assertFailsWith<KNodeSystemException> { fhSync.sync().await() }
        assertEquals("EBADF", syncEbadf.code)
        val datasyncEbadf = assertFailsWith<KNodeSystemException> { fhSync.datasync().await() }
        assertEquals("EBADF", datasyncEbadf.code)
        val readEbadf = assertFailsWith<KNodeSystemException> { fhSync.readFile().await() }
        assertEquals("EBADF", readEbadf.code)
        val statEbadf = assertFailsWith<KNodeSystemException> { fhSync.stat().await() }
        assertEquals("EBADF", statEbadf.code)
        null
    }
}
