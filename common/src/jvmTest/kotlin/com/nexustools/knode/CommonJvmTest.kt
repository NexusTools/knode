package com.nexustools.knode

import com.nexustools.knode.api.KNodePathModule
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
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CommonJvmTest {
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

    @AfterTest
    fun tearDown() {
        KNodeModuleRegistry.clear()
    }

    @Test
    fun eventLoopRunAsyncHandlesTimersBeforeExitAndStop(): Unit = runBlocking {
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
        assertEquals(0, exitCode)
        assertEquals(listOf("nextTick", "timer-5ms", "beforeExit-imm", "exit-0"), trace)

        val stoppedLoop = KNodeEventLoop()
        stoppedLoop.setTimeout(5000L) { }
        stoppedLoop.setTimeout(2L) { stoppedLoop.stop(9) }
        assertEquals(9, stoppedLoop.runAsync())
    }

    @Test
    fun dynamicLibraryLoaderHandlesMissingAndValidProviders() {
        assertFalse(KNodeDynamicLibraryLoader.loadModuleSymbol("nonexistent_knode_native_lib_xyz", "sym"))
        assertFalse(KNodeDynamicLibraryLoader.isLibraryLoaded("nonexistent_knode_native_lib_xyz"))
        assertFalse(KNodeDynamicLibraryLoader.loadProviderClass("com.nexustools.knode.DoesNotExistProvider"))
        assertFalse(KNodeDynamicLibraryLoader.loadProviderClass("java.lang.String"))

        assertTrue(KNodeDynamicLibraryLoader.loadProviderClass(ConstructorProvider::class.java.name))
        assertTrue(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH))

        // Cached provider re-registers cleanly after registry clear
        KNodeModuleRegistry.clear()
        assertFalse(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH))
        assertTrue(KNodeDynamicLibraryLoader.loadProviderClass(ConstructorProvider::class.java.name))
        assertTrue(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH))

        KNodeModuleRegistry.clear()
        assertTrue(KNodeDynamicLibraryLoader.loadProviderClass(SingletonProvider::class.java.name))
        assertTrue(KNodeModuleRegistry.isRegistered(KNodeModuleId.PATH))
    }

    @Test
    fun platformSupportThreadLocalAndWaitSignalWorkAcrossThreads() {
        val loop = KNodeEventLoop()
        val prev = KNodeLoopPlatformSupport.currentLoop()
        KNodeLoopPlatformSupport.setCurrentLoop(loop)
        assertSame(loop, KNodeLoopPlatformSupport.currentLoop())

        var workerLoop: KNodeEventLoop? = loop
        val t = thread {
            workerLoop = KNodeLoopPlatformSupport.currentLoop()
        }
        t.join()
        assertNull(workerLoop)
        KNodeLoopPlatformSupport.setCurrentLoop(prev)

        val signal = KNodePlatformWaitSignal()
        signal.awaitMillis(0L)
        signal.awaitMillis(2L)
        signal.signal()
        signal.awaitMillis(-1L) // returns immediately because already signaled
    }

    @Test
    fun autoPumpFutureTimersExternalRefAndForegroundHandoffWork(): Unit = runBlocking {
        val loop = KNodeEventLoop(autoPump = true)
        val trace = mutableListOf<String>()

        // 1. Auto-pump with external ref (waitMs < 0) woken by removeRef
        loop.addRef()
        delay(25L)
        assertTrue(loop.isAutoPumping)
        loop.nextTick { trace.add("woken-tick") }
        loop.removeRef()
        val deadline = System.currentTimeMillis() + 2000L
        while (loop.isAutoPumping && System.currentTimeMillis() < deadline) {
            delay(5L)
        }
        assertFalse(loop.isAutoPumping)
        assertEquals(listOf("woken-tick"), trace)

        // 2. Auto-pump with future timer (waitMs > 0) + dispatcher switch + runAsync handoff
        loop.setTimeout(500L) { trace.add("late-timer") }
        delay(20L)
        assertTrue(loop.isAutoPumping)
        loop.callbackDispatcher = Dispatchers.IO
        delay(20L)
        val stopper = launch {
            delay(30L)
            loop.stop(5)
        }
        assertEquals(5, loop.runAsync())
        stopper.join()
        assertFalse(loop.isAutoPumping)

        // 3. runAsync waiting on external ref (waitMs < 0 branch in runAsync)
        val refLoop = KNodeEventLoop()
        refLoop.addRef()
        val releaser = launch {
            delay(25L)
            refLoop.nextTick { trace.add("ref-released") }
            refLoop.removeRef()
        }
        assertEquals(0, refLoop.runAsync())
        releaser.join()
        assertTrue(trace.contains("ref-released"))
    }
}
