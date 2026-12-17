package com.nexustools.knode.webrtc.internal

import com.nexustools.knode.webrtc.RtcConfiguration
import com.nexustools.knode.webrtc.RtcDataChannel
import com.nexustools.knode.webrtc.RtcDataChannelInit
import com.nexustools.knode.webrtc.RtcIceCandidate
import com.nexustools.knode.webrtc.RtcIceConnectionState
import com.nexustools.knode.webrtc.RtcIceGatheringState
import com.nexustools.knode.webrtc.RtcPeerConnectionState
import com.nexustools.knode.webrtc.RtcSessionDescription
import com.nexustools.knode.webrtc.RtcSignalingState
import com.nexustools.knode.webrtc.RtcStatsReport

internal interface WebRtcBrowserPeerListener {
    fun onSignalingStateChange(state: RtcSignalingState)
    fun onIceGatheringStateChange(state: RtcIceGatheringState)
    fun onIceConnectionStateChange(state: RtcIceConnectionState)
    fun onConnectionStateChange(state: RtcPeerConnectionState)
    fun onIceCandidate(candidate: RtcIceCandidate?)
    fun onDataChannel(channel: RtcDataChannel)
    fun onNegotiationNeeded()
    fun onIceCandidateError(message: String)
}

internal interface WebRtcBrowserPeerDriver {
    val signalingState: RtcSignalingState
    val iceGatheringState: RtcIceGatheringState
    val iceConnectionState: RtcIceConnectionState
    val connectionState: RtcPeerConnectionState
    val localDescription: RtcSessionDescription?
    val remoteDescription: RtcSessionDescription?
    val currentLocalDescription: RtcSessionDescription?
    val currentRemoteDescription: RtcSessionDescription?
    val pendingLocalDescription: RtcSessionDescription?
    val pendingRemoteDescription: RtcSessionDescription?

    suspend fun createOffer(iceRestart: Boolean): RtcSessionDescription
    suspend fun createAnswer(): RtcSessionDescription
    suspend fun setLocalDescription(description: RtcSessionDescription?)
    suspend fun setRemoteDescription(description: RtcSessionDescription)
    suspend fun addIceCandidate(candidate: RtcIceCandidate?)
    fun createDataChannel(label: String, options: RtcDataChannelInit): RtcDataChannel
    fun setConfiguration(configuration: RtcConfiguration)
    fun restartIce()
    suspend fun getStats(): RtcStatsReport
    fun close()
}
