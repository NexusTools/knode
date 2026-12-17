package com.nexustools.knode.ipc

import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import android.os.RemoteException
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import java.io.FileDescriptor
import java.util.NoSuchElementException

private class FakeServiceBinder(
    var alive: Boolean = true,
    var failLinkToDeath: Boolean = false,
    var failUnlink: Boolean = false
) : IBinder {
    var linkedRecipient: IBinder.DeathRecipient? = null

    override fun getInterfaceDescriptor(): String? = AndroidServiceIpcProtocol.INTERFACE_DESCRIPTOR
    override fun pingBinder(): Boolean = alive
    override fun isBinderAlive(): Boolean = alive
    override fun queryLocalInterface(descriptor: String): IInterface? = null
    override fun dump(fd: FileDescriptor, args: Array<out String>?) {}
    override fun dumpAsync(fd: FileDescriptor, args: Array<out String>?) {}
    override fun transact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean = false

    override fun linkToDeath(recipient: IBinder.DeathRecipient, flags: Int) {
        if (failLinkToDeath) throw RemoteException("linkToDeath failed")
        linkedRecipient = recipient
    }

    override fun unlinkToDeath(recipient: IBinder.DeathRecipient, flags: Int): Boolean {
        if (failUnlink) throw NoSuchElementException("not registered")
        if (linkedRecipient === recipient) {
            linkedRecipient = null
        }
        return true
    }
}

private class FakeBindContext(
    var bindResult: Boolean = true,
    var throwOnBind: Boolean = false,
    var throwOnUnbind: Boolean = false
) : ContextWrapper(null) {
    var bindCalls = 0
    var unbindCalls = 0

    override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean {
        bindCalls++
        if (throwOnBind) throw SecurityException("denied")
        return bindResult
    }

    override fun unbindService(conn: ServiceConnection) {
        unbindCalls++
        if (throwOnUnbind) throw IllegalArgumentException("not registered")
    }
}

@JestSuite
val androidServiceIpcSuite = jestSuite("AndroidServiceIpc") {
    it("covers AndroidServiceIpcBinder callback registration, death pruning, oversized bounds, and async broadcasts") {
        val binder = AndroidServiceIpcBinder(config = IpcConfig(maxPacketBytes = 256)) { pkt ->
            pkt.copy(type = "ack")
        }
        binder.setPacketHandler { it }

        val deadBinder = FakeServiceBinder(alive = false)
        expect(binder.registerCallback(deadBinder)).toBe(false)

        val failLinkBinder = FakeServiceBinder(alive = true, failLinkToDeath = true)
        expect(binder.registerCallback(failLinkBinder)).toBe(false)

        val goodBinder = FakeServiceBinder(alive = true)
        expect(binder.registerCallback(goodBinder)).toBe(true)
        // Duplicate registration returns true cleanly
        expect(binder.registerCallback(goodBinder)).toBe(true)
        expect(binder.callbackCount()).toBe(1)

        // Simulating death unregisters callback cleanly
        goodBinder.linkedRecipient?.binderDied()
        expect(binder.callbackCount()).toBe(0)
        expect(binder.unregisterCallback(goodBinder)).toBe(false)

        // Unlinking when unlinkToDeath throws NoSuchElementException is handled
        val unlinkFailBinder = FakeServiceBinder(alive = true, failUnlink = true)
        expect(binder.registerCallback(unlinkFailBinder)).toBe(true)
        expect(binder.unregisterCallback(unlinkFailBinder)).toBe(true)

        // Dead registered callback is pruned cleanly without Parcel.obtain()
        val goesDeadBinder = FakeServiceBinder(alive = true)
        expect(binder.registerCallback(goesDeadBinder)).toBe(true)
        goesDeadBinder.alive = false
        expect(binder.sendToCallback(goesDeadBinder, IpcPacket(id = 1L, type = "cb"))).toBe(false)
        expect(binder.callbackCount()).toBe(0)

        // Empty broadcast & async broadcast return 0
        expect(binder.dispatchToClient(IpcPacket(id = 2L, type = "empty"))).toBe(false)
        expect(binder.broadcastPacketPromise(IpcPacket(id = 3L, type = "p")).await()).toBe(0)
        expect(binder.broadcastPacketAsync(IpcPacket(id = 4L, type = "a"))).toBe(0)

        // Oversized packet guards
        val oversized = IpcPacket(id = 5L, type = "big", payload = BinaryValue.ofBytes(ByteArray(512)))
        expect { binder.broadcastPacket(oversized) }.toThrow(IpcException::class)
        expect { binder.sendToCallback(FakeServiceBinder(alive = true), oversized) }.toThrow(IpcException::class)

        binder.registerCallback(FakeServiceBinder(alive = true))
        binder.clearCallbacks()
        expect(binder.callbackCount()).toBe(0)
    }

    it("covers AndroidServiceIpcClient bind/unbind, dead binder rejection, disconnected ops, and platform driver stubs") {
        val ctx = FakeBindContext(bindResult = false)
        val client = AndroidServiceIpcClient(ctx, IpcConfig(maxPacketBytes = 256))
        client.setOnPacketReceived { }
        client.setOnConnectionStateChanged { }

        expect(client.isBound).toBe(false)
        expect(client.isConnected).toBe(false)
        expect(client.ping()).toBe(false)
        expect(client.sendPacket(IpcPacket(id = 1L, type = "x"))).toBe(false)
        expect(client.requestPacket(IpcPacket(id = 2L, type = "x"))).toBeNull()
        expect(client.sendPacketAsync(IpcPacket(id = 3L, type = "x"))).toBe(false)
        expect(client.requestPacketAsync(IpcPacket(id = 4L, type = "x"))).toBeNull()
        expect(client.pingAsync()).toBe(false)

        val oversized = IpcPacket(id = 9L, type = "big", payload = BinaryValue.ofBytes(ByteArray(512)))
        expect { client.sendPacket(oversized) }.toThrow(IpcException::class)

        expect(client.bind(Intent())).toBe(false)
        ctx.throwOnBind = true
        expect(client.bind(Intent())).toBe(false)
        ctx.throwOnBind = false
        ctx.bindResult = true
        expect(client.bind(Intent())).toBe(true)
        expect(client.isBound).toBe(true)
        // Re-binding when already bound is idempotent
        expect(client.bind(Intent())).toBe(true)
        expect(ctx.bindCalls).toBe(3)

        expect(client.attachBinder(FakeServiceBinder(alive = false))).toBe(false)
        expect(client.attachBinder(FakeServiceBinder(alive = true, failLinkToDeath = true))).toBe(false)

        ctx.throwOnUnbind = true
        client.unbind()
        expect(client.isBound).toBe(false)

        expect(AndroidServiceIpcBundleCodec.readFromBundle(null)).toBeNull()
        expect(IpcPlatformExtensionInfo.isSupported).toBe(false)
        expect(IpcPlatformExtensionInfo.backendName).toBe("Android")

        val dummyAddr = IpcChannelAddress(IpcChannelAddress.TRANSPORT_UNIX_SOCKET, "/tmp/unused.sock")
        expect { PlatformIpcClientDriver.connect(dummyAddr, 100, IpcConfig()) }
            .toThrow(KNodeUnsupportedCapabilityException::class)
        expect.suspending { PlatformIpcClientDriver.connectPromise(dummyAddr, 100, IpcConfig()).await() }
            .rejects.toThrow(KNodeUnsupportedCapabilityException::class)

        val srvDriver = PlatformIpcServerDriver()
        expect(srvDriver.address).toBeNull()
        expect(srvDriver.isRunning).toBe(false)
        expect { srvDriver.start("ch", "/tmp", IpcConfig()) {} }
            .toThrow(KNodeUnsupportedCapabilityException::class)
        expect.suspending { srvDriver.startPromise("ch", "/tmp", IpcConfig()) {}.await() }
            .rejects.toThrow(KNodeUnsupportedCapabilityException::class)
        srvDriver.close()
        srvDriver.closePromise().await()

        expect(PlatformDescriptorHandleSupport.defaultKind()).toBe(IpcDescriptorHandle.Kind.POSIX_FD)
        expect { PlatformDescriptorHandleSupport.duplicateLocal(IpcDescriptorHandle.Kind.WIN32_HANDLE, 1L) }
            .toThrow(KNodeUnsupportedCapabilityException::class)
        PlatformDescriptorHandleSupport.closeDescriptor(IpcDescriptorHandle.Kind.WIN32_HANDLE, -1L)

        expect(PlatformIpcSharedMemoryDriver.isSupported).toBe(false)
        expect { PlatformIpcSharedMemoryDriver.create("x", 64) }
            .toThrow(KNodeUnsupportedCapabilityException::class)
        expect { PlatformIpcSharedMemoryDriver.open("x", 64) }
            .toThrow(KNodeUnsupportedCapabilityException::class)
        expect {
            PlatformIpcSharedMemoryDriver.openDescriptor(
                IpcDescriptorHandle(1L, IpcDescriptorHandle.Kind.POSIX_FD, ownsHandle = false),
                64
            )
        }.toThrow(KNodeUnsupportedCapabilityException::class)
    }
}
