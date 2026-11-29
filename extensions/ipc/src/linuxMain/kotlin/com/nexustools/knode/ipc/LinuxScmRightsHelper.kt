@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.ipc

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.EINTR
import platform.posix.MSG_CMSG_CLOEXEC
import platform.posix.MSG_NOSIGNAL
import platform.posix.SCM_RIGHTS
import platform.posix.SOL_SOCKET
import platform.posix.cmsghdr
import platform.posix.iovec
import platform.posix.memset
import platform.posix.msghdr
import platform.posix.posix_errno
import platform.posix.recvmsg
import platform.posix.sendmsg

/**
 * Linux LP64 ancillary control message (`SCM_RIGHTS`) helper for passing OS file descriptors
 * over `AF_UNIX` streams via `sendmsg` and `recvmsg`.
 */
internal object LinuxScmRightsHelper {

    private val CMSG_HDR_ALIGNED: Int = ((sizeOf<cmsghdr>().toInt() + 7) and 7.inv())
    private val FD_DATA_SIZE: Int = sizeOf<IntVar>().toInt()
    private val CONTROL_SPACE_ONE_FD: Int = CMSG_HDR_ALIGNED + ((FD_DATA_SIZE + 7) and 7.inv())

    fun sendFrameWithFd(socketFd: Int, framedBytes: ByteArray, fdToSend: Int): Boolean {
        if (framedBytes.isEmpty()) return false
        var sentFirstChunk = false
        var offset = 0

        while (offset < framedBytes.size) {
            if (!sentFirstChunk) {
                val n = sendChunkWithFd(socketFd, framedBytes, offset, framedBytes.size - offset, fdToSend)
                if (n < 0) {
                    if (posix_errno() == EINTR) continue
                    return false
                }
                if (n == 0) return false
                sentFirstChunk = true
                offset += n
            } else {
                val n = sendPlainChunk(socketFd, framedBytes, offset, framedBytes.size - offset)
                if (n < 0) {
                    if (posix_errno() == EINTR) continue
                    return false
                }
                if (n == 0) return false
                offset += n
            }
        }
        return true
    }

    private fun sendChunkWithFd(
        socketFd: Int,
        framedBytes: ByteArray,
        offset: Int,
        len: Int,
        fdToSend: Int
    ): Int = memScoped {
        framedBytes.usePinned { pinned ->
            val iov = alloc<iovec>()
            iov.iov_base = pinned.addressOf(offset)
            iov.iov_len = len.convert()

            val cmsgBuf = allocArray<ByteVar>(CONTROL_SPACE_ONE_FD)
            memset(cmsgBuf, 0, CONTROL_SPACE_ONE_FD.convert())

            val cmsg = cmsgBuf.reinterpret<cmsghdr>()
            cmsg.pointed.cmsg_level = SOL_SOCKET
            cmsg.pointed.cmsg_type = SCM_RIGHTS
            cmsg.pointed.cmsg_len = (CMSG_HDR_ALIGNED + FD_DATA_SIZE).convert()

            val fdPtr = (cmsgBuf + CMSG_HDR_ALIGNED)!!.reinterpret<IntVar>()
            fdPtr.pointed.value = fdToSend

            val msg = alloc<msghdr>()
            memset(msg.ptr, 0, sizeOf<msghdr>().convert())
            msg.msg_iov = iov.ptr
            msg.msg_iovlen = 1.convert()
            msg.msg_control = cmsgBuf
            msg.msg_controllen = CONTROL_SPACE_ONE_FD.convert()

            sendmsg(socketFd, msg.ptr, MSG_NOSIGNAL).toInt()
        }
    }

    private fun sendPlainChunk(socketFd: Int, framedBytes: ByteArray, offset: Int, len: Int): Int =
        memScoped {
            framedBytes.usePinned { pinned ->
                val iov = alloc<iovec>()
                iov.iov_base = pinned.addressOf(offset)
                iov.iov_len = len.convert()

                val msg = alloc<msghdr>()
                memset(msg.ptr, 0, sizeOf<msghdr>().convert())
                msg.msg_iov = iov.ptr
                msg.msg_iovlen = 1.convert()

                sendmsg(socketFd, msg.ptr, MSG_NOSIGNAL).toInt()
            }
        }

    fun recvWithOptionalFds(
        socketFd: Int,
        dst: ByteArray,
        offset: Int,
        maxLen: Int,
        receivedFdsOut: MutableList<Int>
    ): Int = memScoped {
        dst.usePinned { pinned ->
            val iov = alloc<iovec>()
            iov.iov_base = pinned.addressOf(offset)
            iov.iov_len = maxLen.convert()

            val ctrlCap = CONTROL_SPACE_ONE_FD * 4
            val cmsgBuf = allocArray<ByteVar>(ctrlCap)
            memset(cmsgBuf, 0, ctrlCap.convert())

            val msg = alloc<msghdr>()
            memset(msg.ptr, 0, sizeOf<msghdr>().convert())
            msg.msg_iov = iov.ptr
            msg.msg_iovlen = 1.convert()
            msg.msg_control = cmsgBuf
            msg.msg_controllen = ctrlCap.convert()

            val rc = recvmsg(socketFd, msg.ptr, MSG_CMSG_CLOEXEC).toInt()
            if (rc > 0) {
                val ctrlLen = msg.msg_controllen.toInt()
                var pos = 0
                while (pos + sizeOf<cmsghdr>().toInt() <= ctrlLen) {
                    val hdr = (cmsgBuf + pos)!!.reinterpret<cmsghdr>()
                    val cLen = hdr.pointed.cmsg_len.toInt()
                    if (cLen < CMSG_HDR_ALIGNED || pos + cLen > ctrlLen) break
                    if (hdr.pointed.cmsg_level == SOL_SOCKET && hdr.pointed.cmsg_type == SCM_RIGHTS) {
                        val payloadBytes = cLen - CMSG_HDR_ALIGNED
                        val fdCount = payloadBytes / FD_DATA_SIZE
                        val fdArray = (cmsgBuf + pos + CMSG_HDR_ALIGNED)!!.reinterpret<IntVar>()
                        for (i in 0 until fdCount) {
                            val rfd = (fdArray + i)!!.pointed.value
                            if (rfd >= 0) {
                                LinuxUnixSocketAddressHelper.setCloseOnExec(rfd)
                                receivedFdsOut.add(rfd)
                            }
                        }
                    }
                    val step = (cLen + 7) and 7.inv()
                    if (step <= 0) break
                    pos += step
                }
            }
            rc
        }
    }
}
