package com.nexustools.knode.socketio.server

import com.nexustools.knode.socketio.common.SioParser

/**
 * Immutable targeted broadcast builder for Socket.IO server namespaces and sockets
 * supporting `.to(room)`, `.inRoom(room)`, `.except(room)`, deduplicated room delivery,
 * and bulk room management.
 */
class SocketIoBroadcastOperator internal constructor(
    private val namespace: SocketIoNamespace,
    private val targetRooms: Set<String> = emptySet(),
    private val excludedRooms: Set<String> = emptySet(),
    private val excludedSocketIds: Set<String> = emptySet()
) {
    fun to(room: String): SocketIoBroadcastOperator =
        copy(targetRooms = targetRooms + room)

    fun to(vararg rooms: String): SocketIoBroadcastOperator =
        copy(targetRooms = targetRooms + rooms)

    fun inRoom(room: String): SocketIoBroadcastOperator =
        to(room)

    fun inRoom(vararg rooms: String): SocketIoBroadcastOperator =
        to(*rooms)

    fun except(room: String): SocketIoBroadcastOperator =
        copy(excludedRooms = excludedRooms + room)

    fun except(vararg rooms: String): SocketIoBroadcastOperator =
        copy(excludedRooms = excludedRooms + rooms)

    fun emit(event: String, vararg args: Any?) {
        val encoded = SioParser.encodeEvent(
            event = event,
            args = args.toList(),
            namespace = namespace.name,
            ackId = null
        )
        for (socket in resolveRecipientSockets()) {
            socket.sendEncodedPacket(encoded)
        }
    }

    fun fetchSockets(): List<SocketIoServerSocket> =
        resolveRecipientSockets()

    fun socketsJoin(room: String) {
        for (socket in resolveRecipientSockets()) {
            socket.join(room)
        }
    }

    fun socketsLeave(room: String) {
        for (socket in resolveRecipientSockets()) {
            socket.leave(room)
        }
    }

    fun disconnectSockets(closeTransport: Boolean = false) {
        for (socket in resolveRecipientSockets()) {
            socket.disconnect(closeTransport)
        }
    }

    private fun copy(
        targetRooms: Set<String> = this.targetRooms,
        excludedRooms: Set<String> = this.excludedRooms,
        excludedSocketIds: Set<String> = this.excludedSocketIds
    ): SocketIoBroadcastOperator =
        SocketIoBroadcastOperator(
            namespace = namespace,
            targetRooms = targetRooms,
            excludedRooms = excludedRooms,
            excludedSocketIds = excludedSocketIds
        )

    private fun resolveRecipientSockets(): List<SocketIoServerSocket> {
        val excludedByRooms = HashSet<String>(excludedSocketIds)
        for (room in excludedRooms) {
            excludedByRooms.addAll(namespace.roomManager.members(room))
        }

        val candidateIds: Collection<String> = if (targetRooms.isEmpty()) {
            namespace.sockets.keys
        } else {
            val union = LinkedHashSet<String>()
            for (room in targetRooms) {
                union.addAll(namespace.roomManager.members(room))
            }
            union
        }

        val recipients = ArrayList<SocketIoServerSocket>(candidateIds.size)
        for (socketId in candidateIds) {
            if (excludedByRooms.contains(socketId)) continue
            val sock = namespace.sockets[socketId]
            if (sock != null && sock.connected) {
                recipients.add(sock)
            }
        }
        return recipients
    }
}
