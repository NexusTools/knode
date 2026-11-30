package com.nexustools.knode.mobile.android

import android.content.Context
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jvm.KNodeJvmEventLoopHook
import com.nexustools.knode.jvm.KNodeJvmRuntime
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodeModuleRegistry
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicReference

/**
 * Android runtime initializer storing the application [Context] safely without Activity leaks
 * and installing [KNodeAndroidProcessBackend] and [KNodeJvmEventLoopHook].
 */
object KNodeAndroidRuntime {
    private val lock = KNodePlatformLock()
    private val appContextRef = AtomicReference<Context?>(null)
    private var initializedFlag: Boolean = false

    val eventLoopHook: KNodeJvmEventLoopHook
        get() = KNodeJvmRuntime.eventLoopHook

    val processBackend: KNodeAndroidProcessBackend by lazy {
        KNodeAndroidProcessBackend { appContextRef.get() }
    }

    val mainDispatcher: CoroutineDispatcher
        get() = Dispatchers.Main

    val isInitialized: Boolean
        get() = lock.withLock { initializedFlag }

    fun init(
        context: Context,
        eventLoop: KNodeEventLoop = KNodeEventLoop.default,
        lazyDynamicLoading: Boolean = false
    ) {
        val appContext = context.applicationContext ?: context
        lock.withLock {
            appContextRef.set(appContext)
            KNodeProcess.installBackend(processBackend)
            eventLoop.callbackDispatcher = eventLoopHook.defaultDispatcher
            if (lazyDynamicLoading) {
                KNodeModuleRegistry.lazyDynamicLoadingEnabled = true
            }
            initializedFlag = true
        }
    }

    fun applicationContextOrNull(): Context? = appContextRef.get()

    fun requireApplicationContext(): Context =
        appContextRef.get()
            ?: throw KNodeException(
                "KNodeAndroidRuntime.init(context) has not been called",
                code = "ERR_ANDROID_UNINITIALIZED"
            )

    fun createEventLoop(): KNodeEventLoop =
        KNodeEventLoop(hook = eventLoopHook)

    internal fun reset() {
        lock.withLock {
            appContextRef.set(null)
            initializedFlag = false
            KNodeProcess.resetBackend()
        }
    }
}
