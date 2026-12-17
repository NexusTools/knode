package com.nexustools.knode.socketio.server

import com.nexustools.knode.api.KNodeHttpIncomingMessage
import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.api.KNodeHttpServerResponse
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeNetListenOptions
import com.nexustools.knode.model.KNodeSocketAddress
import com.nexustools.knode.promise.KNodePromise

@JestSuite
val socketIoRoomAndBroadcastUnitSuite: JestSuiteNode = jestSuite("SocketIoRoomAndBroadcastUnitSuite") {
    describe("SocketIoRoomManager room membership tracking") {
        it("tracks bidirectional join, leave, and leaveAll operations including missing rooms") {
            val rooms = SocketIoRoomManager()
            rooms.join("sock-1", "room-a")
            rooms.joinAll("sock-1", listOf("room-b", "room-c"))
            rooms.join("sock-2", "room-a")

            expect(rooms.members("room-a")).toEqual(setOf("sock-1", "sock-2"))
            expect(rooms.members("missing")).toEqual(emptySet<String>())
            expect(rooms.roomsOf("sock-1")).toEqual(setOf("room-a", "room-b", "room-c"))

            rooms.leave("sock-1", "room-b")
            rooms.leave("sock-1", "nonexistent")
            expect(rooms.roomsOf("sock-1")).toEqual(setOf("room-a", "room-c"))

            val left = rooms.leaveAll("sock-1")
            expect(left).toEqual(setOf("room-a", "room-c"))
            expect(rooms.leaveAll("sock-1")).toEqual(emptySet<String>())
            expect(rooms.members("room-a")).toEqual(setOf("sock-2"))
            expect(rooms.roomsOf("sock-1")).toEqual(emptySet<String>())
            expect(rooms.allRooms()).toEqual(setOf("room-a"))
        }
    }

    describe("SocketIoServerOptions and EngineIoServer attachment validation") {
        it("rejects invalid port and heartbeat intervals") {
            expect { SocketIoServerOptions(port = 70000) }.toThrow("port")
            expect { SocketIoServerOptions(pingIntervalMs = 0L) }.toThrow("pingIntervalMs")
            expect { SocketIoServerOptions(pingTimeoutMs = -1L) }.toThrow("pingTimeoutMs")
            expect { SocketIoServerOptions(maxHttpBufferSize = 0L) }.toThrow("maxHttpBufferSize")
        }

        it("rejects attaching an httpServer that does not implement WsUpgradeEmitter") {
            val noop = object : KNodeDisposable {
                override val isDisposed: Boolean = false
                override fun dispose() {}
            }
            val bareHttp = object : KNodeHttpServer {
                override val listening: Boolean = false
                override val isDisposed: Boolean = false
                override fun listen(options: KNodeNetListenOptions, listeningListener: (() -> Unit)?) = this
                override fun listen(port: Int, host: String, listeningListener: (() -> Unit)?) = this
                override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
                override fun address(): KNodeSocketAddress? = null
                override fun onRequest(listener: (KNodeHttpIncomingMessage, KNodeHttpServerResponse) -> Unit) = noop
                override fun onListening(listener: () -> Unit) = noop
                override fun onError(listener: (Throwable) -> Unit) = noop
                override fun onClose(listener: () -> Unit) = noop
                override fun dispose() {}
            }
            expect { EngineIoServer(SocketIoServerOptions(httpServer = bareHttp)) }.toThrow("WsUpgradeEmitter")
        }
    }
}
