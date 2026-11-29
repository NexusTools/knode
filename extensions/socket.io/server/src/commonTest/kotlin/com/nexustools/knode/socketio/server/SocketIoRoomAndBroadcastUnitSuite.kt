package com.nexustools.knode.socketio.server

import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

val socketIoRoomAndBroadcastUnitSuite: JestSuiteNode = jestSuite("SocketIoRoomAndBroadcastUnitSuite") {
    describe("SocketIoRoomManager room membership tracking") {
        it("tracks bidirectional join, leave, and leaveAll operations") {
            val rooms = SocketIoRoomManager()
            rooms.join("sock-1", "room-a")
            rooms.joinAll("sock-1", listOf("room-b", "room-c"))
            rooms.join("sock-2", "room-a")

            expect(rooms.members("room-a")).toEqual(setOf("sock-1", "sock-2"))
            expect(rooms.roomsOf("sock-1")).toEqual(setOf("room-a", "room-b", "room-c"))

            rooms.leave("sock-1", "room-b")
            expect(rooms.roomsOf("sock-1")).toEqual(setOf("room-a", "room-c"))

            val left = rooms.leaveAll("sock-1")
            expect(left).toEqual(setOf("room-a", "room-c"))
            expect(rooms.members("room-a")).toEqual(setOf("sock-2"))
            expect(rooms.roomsOf("sock-1")).toEqual(emptySet<String>())
            expect(rooms.allRooms()).toEqual(setOf("room-a"))
        }
    }

    describe("SocketIoServerOptions validation") {
        it("rejects invalid port and heartbeat intervals") {
            expect { SocketIoServerOptions(port = 70000) }.toThrow("port")
            expect { SocketIoServerOptions(pingIntervalMs = 0L) }.toThrow("pingIntervalMs")
            expect { SocketIoServerOptions(pingTimeoutMs = -1L) }.toThrow("pingTimeoutMs")
            expect { SocketIoServerOptions(maxHttpBufferSize = 0L) }.toThrow("maxHttpBufferSize")
        }
    }
}
