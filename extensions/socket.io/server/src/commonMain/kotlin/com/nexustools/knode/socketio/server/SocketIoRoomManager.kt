package com.nexustools.knode.socketio.server

/**
 * Bidirectional socket-to-room membership index for a [SocketIoNamespace].
 */
class SocketIoRoomManager {
    private val roomToSockets = LinkedHashMap<String, LinkedHashSet<String>>()
    private val socketToRooms = LinkedHashMap<String, LinkedHashSet<String>>()

    fun join(socketId: String, room: String) {
        roomToSockets.getOrPut(room) { LinkedHashSet() }.add(socketId)
        socketToRooms.getOrPut(socketId) { LinkedHashSet() }.add(room)
    }

    fun joinAll(socketId: String, rooms: Collection<String>) {
        for (room in rooms) {
            join(socketId, room)
        }
    }

    fun leave(socketId: String, room: String) {
        val members = roomToSockets[room]
        if (members != null) {
            members.remove(socketId)
            if (members.isEmpty()) {
                roomToSockets.remove(room)
            }
        }
        val rooms = socketToRooms[socketId]
        if (rooms != null) {
            rooms.remove(room)
            if (rooms.isEmpty()) {
                socketToRooms.remove(socketId)
            }
        }
    }

    fun leaveAll(socketId: String): Set<String> {
        val joined = socketToRooms.remove(socketId) ?: return emptySet()
        for (room in joined) {
            val members = roomToSockets[room]
            if (members != null) {
                members.remove(socketId)
                if (members.isEmpty()) {
                    roomToSockets.remove(room)
                }
            }
        }
        return joined
    }

    fun members(room: String): Set<String> =
        roomToSockets[room]?.toSet() ?: emptySet()

    fun roomsOf(socketId: String): Set<String> =
        socketToRooms[socketId]?.toSet() ?: emptySet()

    fun allRooms(): Set<String> =
        roomToSockets.keys.toSet()

    fun clear() {
        roomToSockets.clear()
        socketToRooms.clear()
    }
}
