package com.nexustools.knode

import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.loop.KNodeLoopPlatformSupport
import com.nexustools.knode.loop.KNodePlatformWaitSignal
import com.nexustools.knode.model.KNodeParsedPath
import com.nexustools.knode.runtime.KNodeBuiltinModuleProvider
import com.nexustools.knode.runtime.KNodeDynamicLibraryLoader
import com.nexustools.knode.runtime.KNodeModuleId
import com.nexustools.knode.runtime.KNodeModuleRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.concurrent.thread

internal object CommonJvmTestProviders {
    private class DummyPathModule : KNodePathModule {
        override val sep: String = "/"
        override val delimiter: String = ":"
        override val posix: KNodePathModule get() = this
        override val win32: KNodePathModule get() = this
        override fun resolve(vararg paths: String): String = ""
        override fun normalize(path: String): String = path
        override fun isAbsolute(path: String): Boolean = path.startsWith("/")
        override fun join(vararg paths: String): String = paths.joinToString("/")
        override fun relative(from: String, to: String): String = to
        override fun toNamespacedPath(path: String): String = path
        override fun dirname(path: String): String = ""
        override fun basename(path: String, suffix: String?): String = path
        override fun extname(path: String): String = ""
        override fun parse(path: String): KNodeParsedPath = KNodeParsedPath()
        override fun format(pathObject: KNodeParsedPath): String = ""
        override fun matchesGlob(path: String, pattern: String): Boolean = false
    }

    class ConstructorProvider : KNodeBuiltinModuleProvider<KNodePathModule> {
        override val moduleId: KNodeModuleId = KNodeModuleId.PATH
        override fun create(): KNodePathModule = DummyPathModule()
    }

    object SingletonProvider : KNodeBuiltinModuleProvider<KNodePathModule> {
        override val moduleId: KNodeModuleId = KNodeModuleId.PATH
        override fun create(): KNodePathModule = DummyPathModule()
    }
}

@JestSuite("CommonJvm")
val commonJvmSuite = jestSuite("CommonJvm") {
    describe("CommonJvm") {
        afterEach {
            KNodeModuleRegistry.clear()
        }

        it("eventLoopRunAsyncHandlesTimersBeforeExitAndStop") {
            val loop = KNodeEventLoop()
            val trace = mutableListOf<String>()
            var beforeExitCount = 0

            loop.onBeforeExit {
                beforeExitCount++
                if (beforeExitCount == 1) {
                    loop.setImmediate { trace.add("beforeExit-imm") }
                }
            }
            loop.onExit { code -> trace.add("exit-$code") }

            loop.setTimeout(5L) { trace.add("timer-5ms") }
            loop.nextTick { trace.add("nextTick") }

            val exitCode = loop.runAsync()
            expect(exitCode).toBe(0)
            expect(trace).toEqual(listOf("nextTick", "timer-5ms", "beforeExit-imm", "exit-0"))

            val stoppedLoop = KNodeEventLoop()
            stoppedLoop.setTimeout(5000L) { }
            stoppedLoop.setTimeout(2L) { stoppedLoop.stop(9) }
            expect(stoppedLoop.runAsync()).toBe(9)
        }

        it("dynamicLibraryLoaderHandlesMissingAndValidProviders") {
            expect(KNodeDynamicLibraryLoader.loadModuleSymbol("nonexistent_knode_native_lib_xyz", "sym")).toBe(false)
            expect(KNodeDynamicLibraryLoader.isLibraryLoaded("nonexistent_knode_native_lib_xyz")).toBe(false)
            expect(KNodeDynamicLibraryLoader.loadProviderClass("com.nexustools.knode.DoesNotExistProvider")).toBe(false)
            expect(KNodeDynamicLibraryLoader.loadProviderClass("java.lang.String")).toBe(false)

            expect(KNodeDynamicLibraryLoader.loadProviderClass(CommonJvmTestProviders.ConstructorProvider::class.java.name)).toBe(true)
            expect(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)).toBe(true)

            // Cached provider re-registers cleanly after registry clear
            KNodeModuleRegistry.clear()
            expect(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)).toBe(false)
            expect(KNodeDynamicLibraryLoader.loadProviderClass(CommonJvmTestProviders.ConstructorProvider::class.java.name)).toBe(true)
            expect(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)).toBe(true)

            KNodeModuleRegistry.clear()
            expect(KNodeDynamicLibraryLoader.loadProviderClass(CommonJvmTestProviders.SingletonProvider::class.java.name)).toBe(true)
            expect(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH)).toBe(true)
        }

        it("platformSupportThreadLocalAndWaitSignalWorkAcrossThreads") {
            val loop = KNodeEventLoop()
            val prev = KNodeLoopPlatformSupport.currentLoop()
            KNodeLoopPlatformSupport.setCurrentLoop(loop)
            expect(KNodeLoopPlatformSupport.currentLoop()).toBe(loop)

            var workerLoop: KNodeEventLoop? = loop
            val t = thread {
                workerLoop = KNodeLoopPlatformSupport.currentLoop()
            }
            t.join()
            expect(workerLoop).toBeNull()
            KNodeLoopPlatformSupport.setCurrentLoop(prev)

            val signal = KNodePlatformWaitSignal()
            signal.awaitMillis(0L)
            signal.awaitMillis(2L)
            signal.signal()
            signal.awaitMillis(-1L) // returns immediately because already signaled
        }

        it("autoPumpFutureTimersExternalRefAndForegroundHandoffWork") {
            val loop = KNodeEventLoop(autoPump = true)
            val trace = mutableListOf<String>()

            // 1. Auto-pump with external ref (waitMs < 0) woken by removeRef
            loop.addRef()
            delay(25L)
            expect(loop.isAutoPumping).toBe(true)
            loop.nextTick { trace.add("woken-tick") }
            loop.removeRef()
            val deadline = System.currentTimeMillis() + 2000L
            while (loop.isAutoPumping && System.currentTimeMillis() < deadline) {
                delay(5L)
            }
            expect(loop.isAutoPumping).toBe(false)
            expect(trace).toEqual(listOf("woken-tick"))

            // 2. Auto-pump with future timer (waitMs > 0) + dispatcher switch + runAsync handoff
            loop.setTimeout(500L) { trace.add("late-timer") }
            delay(20L)
            expect(loop.isAutoPumping).toBe(true)
            loop.callbackDispatcher = Dispatchers.IO
            delay(20L)
            val stopper = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
                delay(30L)
                loop.stop(5)
            }
            expect(loop.runAsync()).toBe(5)
            stopper.join()
            expect(loop.isAutoPumping).toBe(false)

            // 3. runAsync waiting on external ref (waitMs < 0 branch in runAsync)
            val refLoop = KNodeEventLoop()
            refLoop.addRef()
            val releaser = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
                delay(25L)
                refLoop.nextTick { trace.add("ref-released") }
                refLoop.removeRef()
            }
            expect(refLoop.runAsync()).toBe(0)
            releaser.join()
            expect(trace.contains("ref-released")).toBe(true)
        }

        it("foregroundContentionAndSuspendingCancellationHandoffWorkSafely") {
            // 1. Blocking acquireForegroundBlocking while AUTO_PUMPING has an in-flight tick (line 781)
            val loop1 = KNodeEventLoop(autoPump = true)
            val inTick = kotlinx.coroutines.CompletableDeferred<Unit>()
            val gate = KNodePlatformWaitSignal()
            loop1.setTimeout(0L) {
                inTick.complete(Unit)
                gate.awaitMillis(35L)
            }
            kotlinx.coroutines.withTimeout(2_000L) { inTick.await() }
            var ranSecond = false
            loop1.nextTick { ranSecond = true }
            expect(loop1.run()).toBe(0)
            expect(ranSecond).toBe(true)
            loop1.setAutoPumpEnabled(false)

            // 2. Blocking runOnce waiting on concurrent FOREGROUND runner (line 796)
            val loop2 = KNodeEventLoop()
            val fgEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            loop2.addRef()
            val fgThread = thread {
                loop2.nextTick {
                    fgEntered.complete(Unit)
                }
                loop2.setTimeout(30L) {
                    loop2.removeRef()
                }
                loop2.run()
            }
            kotlinx.coroutines.withTimeout(2_000L) { fgEntered.await() }
            loop2.runOnce()
            fgThread.join()

            // 3. Suspending runAsync waiting on in-flight AUTO_PUMPING tick, then cancelled mid-handoff (lines 834, 846-867)
            val loop3 = KNodeEventLoop(autoPump = true)
            val pumpBusy = kotlinx.coroutines.CompletableDeferred<Unit>()
            val releasePump = KNodePlatformWaitSignal()
            loop3.setTimeout(0L) {
                pumpBusy.complete(Unit)
                releasePump.awaitMillis(200L)
            }
            kotlinx.coroutines.withTimeout(2_000L) { pumpBusy.await() }
            val cancelJob = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch {
                loop3.runAsync()
            }
            delay(25L)
            cancelJob.cancel()
            cancelJob.join()
            releasePump.signal()
            loop3.setAutoPumpEnabled(false)
            loop3.stop(0)

            // 4. Suspending runAsync waiting while FOREGROUND is active (line 837)
            val loop4 = KNodeEventLoop()
            val fg4 = kotlinx.coroutines.CompletableDeferred<Unit>()
            loop4.addRef()
            val t4 = thread {
                loop4.nextTick { fg4.complete(Unit) }
                loop4.setTimeout(25L) { loop4.removeRef() }
                loop4.run()
            }
            kotlinx.coroutines.withTimeout(2_000L) { fg4.await() }
            expect(loop4.runAsync()).toBe(0)
            t4.join()
        }
    }
}
